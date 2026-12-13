package app.plait.backup

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.StatFs
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InstalledApp(val packageName: String, val label: String, val system: Boolean, val info: ApplicationInfo, val installedAt: Long = 0L)

/** How the Backup apps list is sorted (the filter sheet, as in DataBackup). */
enum class AppSort(val label: String) { NAME("A-Z"), INSTALL_TIME("Installation time"), DATA_SIZE("Data size") }

enum class Flow(val verb: String, val title: String) {
    BACKUP("Backing up", "Backup"), RESTORE("Restoring", "Restore"),
    /** Deleting backups: picked from the same list as Restore, but with its own selection and no setup step. */
    DELETE("Deleting", "Delete"),
    /** Copying backups from the phone to the network share ([ShareTarget]). No grant: only the archive files move. */
    COPY("Copying to the share", "Copy to share"),
}

/** Where the Backups list looks: everywhere, only the phone, or only the network share. */
enum class Where { ALL, PHONE, SHARE }

enum class ItemState { WAITING, RUNNING, DONE, FAILED }

/** Per-app choice, switched by tapping the badge in the app list (as in DataBackup). */
enum class AppMode(val label: String, val parts: Set<Part>) {
    FULL("APK and data", Part.entries.toSet()),
    APK("APK only", setOf(Part.APK)),
    DATA("Data only", Part.entries.toSet() - Part.APK);

    fun next() = entries[(ordinal + 1) % entries.size]
}

class JobItem(val packageName: String, val label: String) {
    var state by mutableStateOf(ItemState.WAITING)
}

data class HistoryEntry(val at: Long, val flow: Flow, val ok: Int, val total: Int, val apps: List<String>) {
    companion object {
        internal fun encode(entries: List<HistoryEntry>): String = entries.joinToString("\n") {
            "${it.at}|${it.flow.name}|${it.ok}|${it.total}|${it.apps.joinToString(",")}"
        }

        internal fun decode(text: String): List<HistoryEntry> =
            text.lines().mapNotNull { line ->
                val f = line.split('|')
                if (f.size < 5) return@mapNotNull null
                // An entry type this version does not know (written by a newer one) is skipped, not a crash
                val flow = runCatching { Flow.valueOf(f[1]) }.getOrNull() ?: return@mapNotNull null
                val at = f[0].toLongOrNull() ?: return@mapNotNull null
                val ok = f[2].toIntOrNull() ?: return@mapNotNull null
                val total = f[3].toIntOrNull() ?: return@mapNotNull null
                HistoryEntry(at, flow, ok, total, f[4].split(',').filter { it.isNotEmpty() })
            }
    }
}

class BackupViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx get() = getApplication<Application>()
    val userId = Process.myUserHandle().hashCode() // UserHandle.getIdentifier() is hidden; hashCode returns it

    // The archive folder chosen in Settings, read before the backend exists
    init {
        BackupFolder.load(app)
        InstallerSetting.load(app)
    }

    // The PlaitOS system service when the ROM has it; the root dev backend on the rooted phone
    val backend: Backend = SystemBackend.create(app)
        ?: if (BuildConfig.ROOT_FALLBACK) DevRootBackend(app) else NoServiceBackend()

    /** What restored apps are recorded as installed by (see [InstallerSetting]). */
    var installerChoice by mutableStateOf(InstallerSetting.choice)

    fun chooseInstaller(c: InstallerChoice) {
        InstallerSetting.set(ctx, c)
        installerChoice = c
    }

    /** The folder archives are written to and read from (see [BackupFolder]). */
    var backupDir by mutableStateOf(BackupFolder.userPath)
    var backendProblem by mutableStateOf<String?>("Checking…")
    var apps by mutableStateOf<List<InstalledApp>>(emptyList())
    var archives by mutableStateOf<List<ArchiveApp>>(emptyList())
    var showSystem by mutableStateOf(false)
    var showWithBackup by mutableStateOf(true)
    var showWithoutBackup by mutableStateOf(true)
    // The restore list's own pair (in place of "have / have no backups", which is always true there)
    var showInstalled by mutableStateOf(true)
    var showNotInstalled by mutableStateOf(true)
    var sort by mutableStateOf(AppSort.NAME)
    var sortAscending by mutableStateOf(true)
    /** Data sizes for sorting by size, measured when that sort is first chosen. */
    val dataSizes = androidx.compose.runtime.mutableStateMapOf<String, Long>()
    var query by mutableStateOf("")
    var parts by mutableStateOf(Part.entries.toSet())
    val selectedApps = mutableStateListOf<String>()
    val selectedArchives = mutableStateListOf<String>()
    /** Backups picked for deleting: a list of its own, so a Restore selection never carries over into a delete. */
    val selectedForDelete = mutableStateListOf<String>()
    var deleting by mutableStateOf(false)
        private set
    val modes = androidx.compose.runtime.mutableStateMapOf<String, AppMode>()

    /** The list a flow's selection screen works on. */
    fun selection(flow: Flow) = when (flow) {
        Flow.BACKUP -> selectedApps
        Flow.RESTORE, Flow.COPY -> selectedArchives
        Flow.DELETE -> selectedForDelete
    }

    /**
     * Deletes the backups in [selectedForDelete] (this user's), then reloads the list. Calls [done] with what to tell the
     * person. Deleted backups are dropped from both selections so failed deletions can be retried.
     */
    val archiveOperationBusy: Boolean get() = running || deleting || importing || ScheduledRun.running

    fun deleteSelected(done: (String) -> Unit) {
        if (archiveOperationBusy) return
        val pkgs = selectedForDelete.toList()
        if (pkgs.isEmpty()) return
        deleting = true
        viewModelScope.launch {
            val message = try {
                archiveRefresh?.join()
                val problems = mutableListOf<String>()
                val onShareToo = shareArchives.filter { it.userId == userId }.mapTo(HashSet()) { it.packageName }
                val gone = withContext(Dispatchers.IO) {
                    pkgs.filter { pkg ->
                        try {
                            val local = archive(pkg) == null || backend.deleteArchive(pkg, userId) { problems += it }
                            val remote = pkg !in onShareToo || deleteFromShare(pkg, problems)
                            local && remote
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            problems += "Could not delete the backup of $pkg"
                            android.util.Log.w("PlaitBackup", "Backup deletion failed for $pkg", failure)
                            false
                        }
                    }.toSet()
                }
                selectedForDelete.removeAll(gone)
                selectedArchives.removeAll(gone)
                archives = archives.filterNot { it.userId == userId && it.packageName in gone }
                shareArchives = shareArchives.filterNot { it.userId == userId && it.packageName in gone }
                val refreshed = try {
                    archives = withContext(Dispatchers.IO) { backend.listArchives() }
                    true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    android.util.Log.w("PlaitBackup", "Could not refresh backups after deletion", failure)
                    false
                }
                recordHistory(HistoryEntry(System.currentTimeMillis(), Flow.DELETE, gone.size, pkgs.size, pkgs))
                val failed = pkgs.size - gone.size
                val result = when {
                    failed == 0 -> "Deleted ${gone.size} backup${if (gone.size == 1) "" else "s"}"
                    gone.isEmpty() -> "Nothing deleted: ${problems.firstOrNull() ?: "the backups could not be removed"}"
                    else -> "Deleted ${gone.size}, $failed could not be removed"
                }
                if (refreshed) result else "$result. Couldn’t refresh the backup list."
            } finally {
                deleting = false
            }
            done(message)
        }
    }

    fun mode(pkg: String) = modes[pkg] ?: AppMode.FULL
    fun cycleMode(pkg: String) { modes[pkg] = mode(pkg).next() }

    // Setup options
    var resetSelection by mutableStateOf(false)
    var trustForeign by mutableStateOf(false)

    // Encryption: the current passphrase's key is wrapped in Keystore; older archives may need another passphrase
    var hasPassphrase by mutableStateOf(KeyRing.hasPassphrase(app))
    var passphraseBusy by mutableStateOf(false)
    var olderPassphrase by mutableStateOf("")

    /** The result of the last passphrase check: null (none yet or running), true or false. */
    var passphraseCheck by mutableStateOf<Boolean?>(null)
        private set
    var passphraseChecking by mutableStateOf(false)
        private set

    fun checkPassphrase(pass: String) {
        if (passphraseChecking || pass.isEmpty()) return
        passphraseChecking = true
        passphraseCheck = null
        passphraseCheckJob = viewModelScope.launch {
            try {
                passphraseCheck = withContext(Dispatchers.Default) {
                    val chars = pass.toCharArray()
                    try { KeyRing.checkPassphrase(ctx, chars) } finally { chars.fill('\u0000') }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                android.util.Log.w("PlaitBackup", "Could not check the passphrase", e)
            } finally {
                if (kotlin.coroutines.coroutineContext[Job]?.isActive == true) passphraseChecking = false
            }
        }
    }

    private var passphraseCheckJob: Job? = null

    fun clearPassphraseCheck() {
        passphraseCheckJob?.cancel()
        passphraseChecking = false
        passphraseCheck = null
    }

    fun setPassphrase(pass: String) {
        if (passphraseBusy) return
        clearPassphraseCheck()
        passphraseBusy = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.Default) {
                    val chars = pass.toCharArray()
                    try { KeyRing.setPassphrase(ctx, chars) } finally { chars.fill('\u0000') }
                }
                hasPassphrase = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                android.util.Log.w("PlaitBackup", "Could not set the passphrase", e)
            } finally {
                passphraseBusy = false
            }
        }
    }

    fun forgetPassphrase() {
        if (passphraseBusy || archiveOperationBusy) return
        passphraseBusy = true
        clearPassphraseCheck()
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { KeyRing.forget(ctx) }
                hasPassphrase = false
            } finally {
                passphraseBusy = false
            }
        }
    }
    var selectionBytes by mutableStateOf<Long?>(null)

    // The running (or last) job
    var jobFlow by mutableStateOf(Flow.BACKUP)
    private var runningState by mutableStateOf(false)
    /** A backup, restore or copy is running from the screens ([AppJobs] tells a scheduled run to wait). */
    var running: Boolean
        get() = runningState
        set(value) { runningState = value; AppJobs.busy = value }
    var phase by mutableStateOf("")
    var phaseDetail by mutableStateOf("")
    val jobItems = mutableStateListOf<JobItem>()
    val log = mutableStateListOf<String>()

    var history by mutableStateOf(loadHistory())

    private var archiveRefresh: Job? = null

    fun refresh() {
        history = loadHistory()   // a scheduled run may have added to it
        // The app list never waits on root: su can sit on Magisk for a while
        viewModelScope.launch { apps = withContext(Dispatchers.IO) { loadApps() } }
        if (archiveOperationBusy) return
        archiveRefresh?.cancel()
        archiveRefresh = viewModelScope.launch {
            backendProblem = if (backend.needsRoot) "Waiting for root…" else "Checking the backup service…"
            try {
                backendProblem = withContext(Dispatchers.IO) { backend.unavailableReason() }
                archives = if (backendProblem == null) withContext(Dispatchers.IO) { backend.listArchives() } else emptyList()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                android.util.Log.w("PlaitBackup", "Could not refresh backups", e)
                backendProblem = "The backup service is not ready"
            }
        }
    }

    private fun loadApps(): List<InstalledApp> {
        val pm = ctx.packageManager
        val packages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(0)
        }
        return packages
            .mapNotNull { pi -> pi.applicationInfo?.let { pi to it } }
            .filter { (_, it) -> it.packageName != ctx.packageName }
            .map { (pi, it) ->
                val system = it.flags and ApplicationInfo.FLAG_SYSTEM != 0 && it.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0
                InstalledApp(it.packageName, it.loadLabel(pm).toString(), system, it, pi.firstInstallTime)
            }
            .sortedBy { it.label.lowercase() }
    }

    /** This user's backup of [pkg] on the phone. */
    fun archive(pkg: String) = archives.firstOrNull { it.packageName == pkg && it.userId == userId }
    /** This user's backup of [pkg] on the network share. */
    fun shareArchive(pkg: String) = shareArchives.firstOrNull { it.packageName == pkg && it.userId == userId }
    /** The backup of [pkg] wherever it is: the phone's copy first. */
    fun anyArchive(pkg: String) = archive(pkg) ?: shareArchive(pkg)

    /** The name to show: installed first, then the one saved with the archive, then the package name. */
    fun label(pkg: String) = Personal.of(pkg)?.label ?: apps.firstOrNull { it.packageName == pkg }?.label ?: anyArchive(pkg)?.label ?: pkg
    fun appInfo(pkg: String) = apps.firstOrNull { it.packageName == pkg }

    /** True when the Backup list is the phone data one (Call log, texts, ...), false for the apps one. */
    var phoneDataList by mutableStateOf(false)

    /** Call log, messages and contacts, listed above the apps when the backend can back them up. */
    fun visiblePersonal(): List<String> {
        if (!backend.supportsPersonal) return emptyList()
        val q = query.trim().lowercase()
        return Personal.entries.filter { q.isEmpty() || q in it.label.lowercase() }.map { it.target }
    }

    fun visibleApps(): List<InstalledApp> {
        val q = query.trim().lowercase()
        val backedUp = archives.filter { it.userId == userId }.mapTo(HashSet()) { it.packageName }
        val list = apps.filter { showSystem || !it.system }
            .filter { if (it.packageName in backedUp) showWithBackup else showWithoutBackup }
            .filter { q.isEmpty() || q in it.label.lowercase() || q in it.packageName.lowercase() }
        val sorted = when (sort) {
            AppSort.NAME -> list.sortedBy { it.label.lowercase() }
            AppSort.INSTALL_TIME -> list.sortedBy { it.installedAt }
            AppSort.DATA_SIZE -> list.sortedBy { dataSizes[it.packageName] ?: 0L }
        }
        return if (sortAscending) sorted else sorted.reversed()
    }

    fun chooseSort(value: AppSort) {
        if (sort == value) sortAscending = !sortAscending else { sort = value; sortAscending = value == AppSort.NAME }
        if (value == AppSort.DATA_SIZE && dataSizes.isEmpty()) measureAllApps()
    }

    /** Each app's size for sorting: storage stats with usage access, else its APKs (the same order of magnitude for most apps). */
    private fun measureAllApps() {
        val installed = apps
        viewModelScope.launch {
            val sizes = withContext(Dispatchers.IO) {
                installed.associate { a -> a.packageName to (measureWithStorageStats(listOf(a.packageName)) ?: measureApks(listOf(a.packageName))) }
            }
            dataSizes.putAll(sizes)
        }
    }

    /** Which copies the Backups list shows (the chip row). */
    var where by mutableStateOf(Where.ALL)

    /** The restore list (see [ArchiveList]): phone data first, then the apps, filtered and sorted by the same sheet as Backup. */
    fun visibleArchives(): List<ArchiveApp> = ArchiveList.visible(
        ArchiveList.merge(archives.filter { it.userId == userId }, shareArchives.filter { it.userId == userId }, where),
        apps.associate { it.packageName to ArchiveList.Installed(it.system, it.installedAt) }, ::label, query,
        showSystem, showInstalled, showNotInstalled, sort, sortAscending,
    )

    /** Chooses where archives go and are restored from (null: the default); the reason it was refused, or null. */
    suspend fun chooseFolder(path: String?): String? {
        if (archiveOperationBusy) return "Wait for the running backup or restore to finish"
        if (path != null) {
            BackupFolder.validate(path)?.let { return it }
            // The PlaitOS backend writes archives itself; the root backend creates the folder as root
            if (backend is SystemBackend) {
                withContext(Dispatchers.IO) { BackupFolder.checkWritable(path) }?.let { return it }
                if (archiveOperationBusy) return "Wait for the running backup or restore to finish"
            }
        }
        BackupFolder.set(ctx, path)?.let { return it }
        backupDir = BackupFolder.userPath
        selectedArchives.clear()
        selectedForDelete.clear()
        archives = emptyList()
        refresh()
        return null
    }

    // ---- import from SMS Backup & Restore ----

    /** One line per file or kind from the last import (what was imported, or why not). */
    val importLog = mutableStateListOf<String>()
    var importing by mutableStateOf(false)
        private set

    /**
     * Turns SMS Backup & Restore's call log and message files into this app's archives (see [SmsBackupXml]); they then
     * show up in Restore like any other phone data. Each kind replaces the archive of that kind in the folder.
     */
    fun importSmsBackupFiles(uris: List<android.net.Uri>) {
        if (archiveOperationBusy || uris.isEmpty()) return
        importing = true
        importLog.clear()
        viewModelScope.launch {
            try {
                archiveRefresh?.join()
                withContext(Dispatchers.IO) {
                    for (uri in uris) {
                        ensureActive()
                        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
                        try {
                            when (readSmsBackupXml(uri, SmsBackupXml::sniff)) {
                                SmsBackupXml.Kind.CALLS -> backend.importPersonal(
                                    Personal.CALL_LOG, userId,
                                    { readSmsBackupXml(uri) { parser ->
                                        SmsBackupXml.sniff(parser)
                                        SmsBackupXml.calls(parser)
                                    } },
                                    ::importNote,
                                )
                                SmsBackupXml.Kind.MESSAGES -> for (kind in listOf(Personal.SMS, Personal.MMS)) {
                                    ensureActive()
                                    backend.importPersonal(kind, userId, { attachment ->
                                        readSmsBackupXml(uri) { parser ->
                                            SmsBackupXml.sniff(parser)
                                            SmsBackupXml.messages(parser, kind == Personal.MMS, attachment)
                                        }
                                    }, ::importNote)
                                }
                                null -> importNote("$name: not an SMS Backup & Restore call log or message file")
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            importNote("$name: ${e.message ?: e.javaClass.simpleName}")
                        }
                    }
                }
                archives = if (backendProblem == null) withContext(Dispatchers.IO) { backend.listArchives() } else emptyList()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                importNote(e.message ?: e.javaClass.simpleName)
            } finally {
                importing = false
            }
        }
    }

    private fun <T> readSmsBackupXml(uri: android.net.Uri, read: (org.xmlpull.v1.XmlPullParser) -> T): T {
        val stream = ctx.contentResolver.openInputStream(uri) ?: error("cannot open the file")
        return stream.use {
            val parser = android.util.Xml.newPullParser()
            parser.setInput(it, null)
            read(parser)
        }
    }

    private fun importNote(line: String) { viewModelScope.launch { importLog.add(line) } }

    // ---- storage ----

    fun storage(): Pair<Long, Long> = runCatching {
        val s = StatFs("/data")
        (s.totalBytes - s.availableBytes) to s.totalBytes
    }.getOrDefault(0L to 0L)

    fun backupsBytes() = archives.sumOf { it.sizeBytes }

    /** True when [selectionBytes] only counts part of the data (APKs; app data could not be measured). */
    var selectionIsMinimum by mutableStateOf(false)

    private var measurementJob: Job? = null

    /** Size of what the selection will back up (or restore), from storage stats on both backends. */
    fun measureSelection(flow: Flow) {
        measurementJob?.cancel()
        selectionBytes = null
        if (flow == Flow.RESTORE) {
            selectionIsMinimum = false
            selectionBytes = selectedArchives.sumOf { anyArchive(it)?.sizeBytes ?: 0L }
            return
        }
        val packages = selectedApps.filter(Layout::isSafePackage)
        measurementJob = viewModelScope.launch {
            val measuredBytes = withContext(Dispatchers.IO) {
                measureWithStorageStats(packages) ?: measureAsRoot(packages)
            }
            val bytes = measuredBytes ?: withContext(Dispatchers.IO) { measureApks(packages) }
            selectionIsMinimum = measuredBytes == null
            selectionBytes = bytes
        }
    }

    /** True when the size can only be a minimum until the user allows usage access (the ROM build has no root to fall back on). */
    val needsUsageAccess: Boolean get() = selectionIsMinimum

    /**
     * App, data (Android/data and obb included) minus cache, which is never backed up. Null without usage access:
     * StorageStatsManager answers for other apps only with it.
     */
    private fun measureWithStorageStats(pkgs: List<String>): Long? {
        val stats = ctx.getSystemService(android.app.usage.StorageStatsManager::class.java)
        var total = 0L
        for (p in pkgs) {
            val ai = runCatching { ctx.packageManager.getApplicationInfo(p, 0) }.getOrNull() ?: continue
            total += try {
                val s = stats.queryStatsForPackage(ai.storageUuid, p, Process.myUserHandle())
                s.appBytes + (s.dataBytes - s.cacheBytes).coerceAtLeast(0)
            } catch (e: SecurityException) {
                return null
            } catch (e: Exception) {
                0L
            }
        }
        return total
    }

    /** The rooted build without usage access: du as root. Null on the ROM build, which has no root code. */
    private fun measureAsRoot(pkgs: List<String>): Long? {
        if (!BuildConfig.ROOT_FALLBACK || backend !is DevRootBackend) return null
        if (pkgs.isEmpty()) return 0L
        val dirs = pkgs.joinToString(" ") { p ->
            "/data/user/$userId/$p /data/user_de/$userId/$p /data/media/$userId/Android/data/$p " +
                "\"$(dirname \"$(pm path $p | head -1 | cut -d: -f2)\")\""
        }
        val r = RootShell.run("du -skc $dirs 2>/dev/null | tail -1", timeoutMinutes = 2)
        return r.out.trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull()?.times(1024)
    }

    /** Just the APKs: what can be measured with no access at all. */
    private fun measureApks(pkgs: List<String>): Long = pkgs.sumOf { p ->
        runCatching {
            val ai = ctx.packageManager.getApplicationInfo(p, 0)
            (listOf(ai.sourceDir) + ai.splitSourceDirs.orEmpty()).sumOf { java.io.File(it).length() }
        }.getOrDefault(0L)
    }

    // ---- jobs ----

    fun startJob(flow: Flow, grant: String): Boolean {
        if (archiveOperationBusy) return false
        val pkgs = if (flow == Flow.BACKUP) selectedApps.toList() else selectedArchives.toList()
        if (pkgs.isEmpty()) return false
        jobFlow = flow
        val extraPassphrase = olderPassphrase.takeIf { flow == Flow.RESTORE && it.isNotEmpty() }?.toCharArray()
        // For the log only, and no content: the length and kinds of characters of what was typed, to tell a keyboard that altered it
        olderPassphrase.takeIf { flow == Flow.RESTORE && it.isNotEmpty() }?.let { t ->
            android.util.Log.i("PlaitKeyRing", "older passphrase typed: length ${t.length}, letters ${t.count { it.isLetter() }}, digits " +
                "${t.count { it.isDigit() }}, spaces ${t.count { it == ' ' }}, other ${t.count { !it.isLetterOrDigit() && it != ' ' }}, " +
                "non-ASCII ${t.count { it.code > 127 }}, first is upper case ${t.first().isUpperCase()}, ends with space ${t.last() == ' '}")
        }
        running = true
        log.clear()
        jobItems.clear()
        jobItems.addAll(pkgs.map { JobItem(it, label(it)) })
        phase = "Preprocessing"
        phaseDetail = "Necessary preparations"
        viewModelScope.launch {
            var ok = 0
            var notCopied = 0
            KeyRing.useExtraPassphrase(extraPassphrase)
            try {
                archiveRefresh?.join()
                jobItems.forEachIndexed { i, item ->
                    phase = flow.verb
                    phaseDetail = "${i + 1} of ${jobItems.size}: ${item.label}"
                    item.state = ItemState.RUNNING
                    val parts = jobParts(flow, item.packageName)
                    val personal = Personal.of(item.packageName)
                    val trust = trustForeign
                    // A backup only on the share comes to the phone first; the backend restores from the phone's folder
                    if (flow == Flow.RESTORE && archive(item.packageName) == null && shareArchive(item.packageName) != null) {
                        phaseDetail = "${i + 1} of ${jobItems.size}: copying ${item.label} from the share"
                        val copied = try {
                            withContext(Dispatchers.IO) { copyFromShare(item.packageName) }
                            true
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            addLog("Failed (${item.packageName}): could not copy it from the share: ${e.message}")
                            false
                        }
                        if (!copied) {
                            item.state = ItemState.FAILED
                            return@forEachIndexed
                        }
                    }
                    val success = try {
                        withContext(Dispatchers.IO) {
                            when {
                                personal != null && flow == Flow.BACKUP -> backend.backupPersonal(grant, personal, userId, ::addLog)
                                personal != null -> backend.restorePersonal(grant, personal, userId, trust, ::addLog)
                                flow == Flow.BACKUP -> backend.backupApp(grant, item.packageName, userId, parts, ::addLog)
                                else -> backend.restoreApp(grant, item.packageName, userId, parts, trust, ::addLog)
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        addLog("Failed (${item.packageName}): ${e.message}")
                        false
                    }
                    if (success && flow == Flow.BACKUP && shareSet && shareCopyAfterBackup) {
                        phaseDetail = "${i + 1} of ${jobItems.size}: copying ${item.label} to the share"
                        try {
                            withContext(Dispatchers.IO) { copyToShare(item.packageName) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            notCopied++
                            addLog("${item.packageName}: backed up on the phone, but not copied to the share: ${e.message}")
                        }
                    }
                    item.state = if (success) ItemState.DONE else ItemState.FAILED
                    if (success) ok++
                }
                phase = if (ok == jobItems.size && notCopied == 0) "Finished" else "Finished with errors"
                phaseDetail = "$ok of ${jobItems.size} succeeded" + if (notCopied > 0) ", $notCopied not copied to the share" else ""
                recordHistory(HistoryEntry(System.currentTimeMillis(), flow, ok, jobItems.size, pkgs))
                if (flow == Flow.BACKUP && ok > 0) {
                    ctx.prefs().edit { putLong("last_backup", System.currentTimeMillis()) }
                }
                archives = withContext(Dispatchers.IO) { backend.listArchives() }
                if (shareSet) refreshShare()
                // Restores install or reinstall apps: the installed list (and its icons) is out of date
                apps = withContext(Dispatchers.IO) { loadApps() }
                if (resetSelection) (if (flow == Flow.BACKUP) selectedApps else selectedArchives).clear()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                addLog(e.message ?: e.javaClass.simpleName)
            } finally {
                KeyRing.useExtraPassphrase(null)
                extraPassphrase?.fill('\u0000')
                running = false
            }
        }
        return true
    }

    private fun jobParts(flow: Flow, pkg: String): Set<Part> {
        val wanted = parts intersect mode(pkg).parts
        if (flow == Flow.BACKUP) return wanted
        // Only restore what this archive actually has
        return wanted intersect (anyArchive(pkg)?.parts ?: emptySet())
    }

    private fun addLog(line: String) {
        viewModelScope.launch(Dispatchers.Main) { log.add(line) }
    }

    // ---- history ----

    fun lastBackup(): Long = ctx.prefs().getLong("last_backup", 0L)

    private fun loadHistory(): List<HistoryEntry> =
        HistoryEntry.decode(ctx.prefs().getString("history", "").orEmpty())

    private fun recordHistory(e: HistoryEntry) {
        history = (listOf(e) + history).take(100)
        ctx.prefs().edit { putString("history", HistoryEntry.encode(history)) }
    }

    // ---- network share ----

    private val share = ShareTarget(app)
    /** True when a share folder is set up. */
    var shareSet by mutableStateOf(share.tree != null)
        private set
    var shareLabel by mutableStateOf(share.label)
        private set
    var shareCopyAfterBackup by mutableStateOf(share.copyAfterBackup)
        private set
    /** The backups on the share, as last listed. */
    var shareArchives by mutableStateOf<List<ArchiveApp>>(emptyList())
        private set
    /** Why the share can't be used right now, or null. */
    var shareProblem by mutableStateOf<String?>(null)
        private set
    var shareLoading by mutableStateOf(false)
        private set
    private var shareRefresh: Job? = null

    /** Lists the backups on the share again (in the background; the list keeps the last answer meanwhile). */
    fun refreshShare() {
        if (!shareSet) { shareArchives = emptyList(); shareProblem = null; return }
        shareRefresh?.cancel()
        shareRefresh = viewModelScope.launch {
            shareLoading = true
            try {
                val problem = withContext(Dispatchers.IO) { share.problem() }
                shareProblem = problem
                if (problem == null) shareArchives = withContext(Dispatchers.IO) { share.listArchives() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                android.util.Log.w("PlaitBackup", "Could not list the share", e)
                shareProblem = e.message ?: "The share did not answer"
            } finally {
                shareLoading = false
            }
        }
    }

    /**
     * Uses the folder the picker returned as the share. Off the main thread: the share answers over the network, and
     * Android carries the caller's thread policy into the provider. [done] gets the reason it failed, or null.
     */
    fun chooseShare(uri: android.net.Uri, done: (String?) -> Unit) {
        if (archiveOperationBusy) return done("Wait for the running backup or restore to finish")
        viewModelScope.launch {
            val problem = try {
                withContext(Dispatchers.IO) { share.choose(uri) }
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: SecurityException) {
                "Android did not keep access to that folder"
            }
            if (problem == null) {
                shareSet = true
                shareLabel = share.label
                refreshShare()
            }
            done(problem)
        }
    }

    fun forgetShare() {
        if (archiveOperationBusy) return
        share.forget()
        shareSet = false
        shareLabel = null
        shareArchives = emptyList()
        shareProblem = null
        if (where == Where.SHARE) where = Where.ALL
    }

    fun chooseCopyAfterBackup(value: Boolean) {
        share.copyAfterBackup = value
        shareCopyAfterBackup = value
    }

    private fun localDir(relative: String) = java.io.File(BackupFolder.userPath, relative)

    private fun copyToShare(pkg: String) {
        val rel = Layout.archiveRelative(pkg, userId) ?: error("not a backup")
        share.upload(rel, localDir(rel))
    }

    private fun copyFromShare(pkg: String) {
        val rel = Layout.archiveRelative(pkg, userId) ?: error("not a backup")
        localDir(rel).parentFile?.mkdirs()
        share.download(rel, localDir(rel))
    }

    private fun deleteFromShare(pkg: String, problems: MutableList<String>): Boolean {
        val rel = Layout.archiveRelative(pkg, userId) ?: return false
        return try {
            share.delete(rel)
        } catch (e: Exception) {
            problems += "Could not delete the share's copy of $pkg: ${e.message}"
            false
        }
    }

    /** Copies the selected backups that are on the phone to the share, as a job on the Processing screen. */
    fun startCopy(): Boolean {
        if (archiveOperationBusy || !shareSet) return false
        val pkgs = selectedArchives.filter { archive(it) != null }
        if (pkgs.isEmpty()) return false
        jobFlow = Flow.COPY
        running = true
        log.clear()
        jobItems.clear()
        jobItems.addAll(pkgs.map { JobItem(it, label(it)) })
        phase = Flow.COPY.verb
        phaseDetail = ""
        viewModelScope.launch {
            var ok = 0
            try {
                jobItems.forEachIndexed { i, item ->
                    phaseDetail = "${i + 1} of ${jobItems.size}: ${item.label}"
                    item.state = ItemState.RUNNING
                    val success = try {
                        withContext(Dispatchers.IO) { copyToShare(item.packageName) }
                        true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        addLog("Failed (${item.packageName}): ${e.message}")
                        false
                    }
                    item.state = if (success) ItemState.DONE else ItemState.FAILED
                    if (success) ok++
                }
                phase = if (ok == jobItems.size) "Finished" else "Finished with errors"
                phaseDetail = "$ok of ${jobItems.size} copied"
                recordHistory(HistoryEntry(System.currentTimeMillis(), Flow.COPY, ok, jobItems.size, pkgs))
                refreshShare()
            } finally {
                running = false
            }
        }
        return true
    }

    // ---- schedule ----

    var schedule by mutableStateOf(BackupSchedule.load(app))
        private set

    fun chooseSchedule(s: BackupSchedule.Settings) {
        BackupSchedule.save(ctx, s)
        schedule = s
    }

    fun nextScheduledRun(): Long? = BackupSchedule.nextRunMillis(ctx)
    fun lastScheduledResult(): Pair<Long, String>? = BackupSchedule.lastResult(ctx)

    // ---- home ----

    /**
     * What "Back up now" on Home backs up: every app that already has a backup on the phone or the share and is still
     * installed, and the phone data when the backend can do it. Nothing to go on yet: empty, and Home sends you to Apps.
     */
    fun everythingAgain(): List<String> {
        val installed = apps.mapTo(HashSet()) { it.packageName }
        val backedUp = (archives + shareArchives).filter { it.userId == userId && Personal.of(it.packageName) == null }
            .map { it.packageName }.filter { it in installed }.distinct()
        val personal = if (backend.supportsPersonal && backedUp.isNotEmpty()) Personal.entries.map { it.target } else emptyList()
        return backedUp + personal
    }

    init {
        refresh()
        refreshShare()
    }

    private fun Context.prefs() = getSharedPreferences("app", Context.MODE_PRIVATE)
}
