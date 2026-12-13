package app.plait.backup

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Runs one scheduled backup (see [BackupSchedule]) as a foreground service with a progress notification: every app that
 * already has a backup and is still installed (each with the parts its last backup had), and the phone data, then a
 * copy of each to the network share when one is set up. Ends with a notification of the result, and sets the next alarm.
 */
class ScheduledBackupService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channel()
        startForeground(PROGRESS_ID, progress("Getting ready…", 0, 0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (started) return START_NOT_STICKY
        started = true
        val due = intent?.getLongExtra(BackupSchedule.EXTRA_DUE, System.currentTimeMillis()) ?: System.currentTimeMillis()
        scope.launch {
            // The screens are running a backup or restore of their own: look again in half an hour
            if (ScheduledRun.running || AppJobs.busy) {
                if (!BackupSchedule.retryLater(this@ScheduledBackupService, due)) {
                    BackupSchedule.recordResult(this@ScheduledBackupService, "Skipped: another backup or restore was running")
                    BackupSchedule.arm(this@ScheduledBackupService)
                }
                finish()
                return@launch
            }
            val wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PlaitBackup:scheduled")
            wake.acquire(6 * 3_600_000L)
            ScheduledRun.running = true
            val result = try {
                withContext(Dispatchers.IO) { run() }
            } catch (e: Exception) {
                android.util.Log.w("PlaitBackup", "Scheduled backup failed", e)
                "Failed: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                ScheduledRun.running = false
                ScheduledRun.progress = ""
                if (wake.isHeld) wake.release()
            }
            BackupSchedule.recordResult(this@ScheduledBackupService, result)
            BackupSchedule.arm(this@ScheduledBackupService)
            notifyResult(result)
            finish()
        }
        return START_NOT_STICKY
    }

    private fun finish() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** The backup itself; the result line for Home and the notification. */
    private fun run(): String {
        val context: Context = this
        BackupFolder.load(context)
        val backend: Backend = SystemBackend.create(application)
            ?: if (BuildConfig.ROOT_FALLBACK) DevRootBackend(context) else NoServiceBackend()
        backend.unavailableReason()?.let { return "Didn't run: $it" }
        if (!KeyRing.hasPassphrase(context)) return "Didn't run: set an encryption passphrase in Backup's settings"
        val grant = Grants.current(context, GrantToken.SCOPE_BACKUP)
            ?: return "Didn't run: turn on \"Allow backups without asking\" in Backup's settings"
        val user = Process.myUserHandle().hashCode()
        val settings = BackupSchedule.load(context)
        val share = ShareTarget(context).takeIf { it.tree != null }

        // What to back up: what has a backup, on the phone or the share, and is still installed
        val local = backend.listArchives().filter { it.userId == user }
        val remote = share?.let { runCatching { it.listArchives() }.getOrNull() }.orEmpty().filter { it.userId == user }
        val pm = packageManager
        val installed = { pkg: String -> runCatching { pm.getApplicationInfo(pkg, 0) }.isSuccess }
        val apps = (local + remote).filter { Personal.of(it.packageName) == null && installed(it.packageName) }
            .distinctBy { it.packageName }
        val personal = if (backend.supportsPersonal && (local + remote).isNotEmpty()) Personal.entries.toList() else emptyList()
        if (apps.isEmpty() && personal.isEmpty()) return "Nothing to back up yet: back something up once from the app"

        val copyToShare = share != null && share.copyAfterBackup && (!settings.shareOnUnmetered || unmetered())
        val total = apps.size + personal.size
        var ok = 0
        var notCopied = 0
        val names = mutableListOf<String>()
        fun step(i: Int, label: String, work: () -> Boolean, pkg: String) {
            ScheduledRun.progress = "${i + 1} of $total: $label"
            notifyProgress("${i + 1} of $total: $label", i, total)
            val done = try { work() } catch (e: Exception) { false }
            if (done) {
                ok++
                if (copyToShare) {
                    val rel = Layout.archiveRelative(pkg, user)
                    try {
                        if (rel != null) share!!.upload(rel, java.io.File(BackupFolder.userPath, rel))
                    } catch (e: Exception) {
                        notCopied++
                    }
                }
            }
            names += pkg
        }
        val log: (String) -> Unit = { android.util.Log.i("PlaitBackup", it) }
        apps.forEachIndexed { i, a ->
            val label = runCatching { pm.getApplicationInfo(a.packageName, 0).loadLabel(pm).toString() }.getOrDefault(a.packageName)
            step(i, label, { backend.backupApp(grant, a.packageName, user, partsFor(a), log) }, a.packageName)
        }
        personal.forEachIndexed { j, kind ->
            step(apps.size + j, kind.label, { backend.backupPersonal(grant, kind, user, log) }, kind.target)
        }

        val prefs = getSharedPreferences("app", Context.MODE_PRIVATE)
        val history = HistoryEntry.decode(prefs.getString("history", "").orEmpty())
        prefs.edit {
            putString("history", HistoryEntry.encode((listOf(HistoryEntry(System.currentTimeMillis(), Flow.BACKUP, ok, total, names)) + history).take(100)))
            if (ok > 0) putLong("last_backup", System.currentTimeMillis())
        }
        return buildString {
            append("Backed up $ok of $total")
            if (share != null && share.copyAfterBackup && !copyToShare) append(" · not copied to the share: no Wi-Fi")
            else if (notCopied > 0) append(" · $notCopied not copied to the share")
        }
    }

    /** What an app's last backup held decides what this one keeps: APK only, data only, or both. */
    private fun partsFor(a: ArchiveApp): Set<Part> = when {
        a.parts == setOf(Part.APK) -> AppMode.APK.parts
        Part.APK !in a.parts -> AppMode.DATA.parts
        else -> AppMode.FULL.parts
    }

    private fun unmetered(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    // ------------------------------------------------------------------ notifications

    private fun channel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Scheduled backups", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progress and result of scheduled backups"
            },
        )
    }

    private fun openApp() = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun progress(text: String, done: Int, total: Int): Notification =
        Notification.Builder(this, CHANNEL)
            .setSmallIcon(app.plait.design.R.drawable.ps_backup)
            .setContentTitle("Scheduled backup")
            .setContentText(text)
            .setProgress(total, done, total == 0)
            .setOngoing(true)
            .setContentIntent(openApp())
            .build()

    private fun notifyProgress(text: String, done: Int, total: Int) =
        getSystemService(NotificationManager::class.java).notify(PROGRESS_ID, progress(text, done, total))

    private fun notifyResult(text: String) {
        getSystemService(NotificationManager::class.java).notify(RESULT_ID,
            Notification.Builder(this, CHANNEL)
                .setSmallIcon(app.plait.design.R.drawable.ps_backup)
                .setContentTitle("Scheduled backup")
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(openApp())
                .build())
    }

    companion object {
        private const val CHANNEL = "scheduled"
        private const val PROGRESS_ID = 1
        private const val RESULT_ID = 2
    }
}

/** Set while the screens run a backup, restore or copy, so a scheduled run waits instead of overlapping it. */
object AppJobs {
    @Volatile var busy = false
}
