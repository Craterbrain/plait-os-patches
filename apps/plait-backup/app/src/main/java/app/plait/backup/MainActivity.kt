package app.plait.backup

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import app.plait.design.PlaitMessageDialog

/** Four sections in the bottom bar (Home, Apps, Phone data, Backups); Setup, Processing, History and Settings open over them. */
class MainActivity : ComponentActivity() {
    private val vm: BackupViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            app.plait.design.PlaitTheme { App(vm) }
        }
    }
}

sealed interface Screen {
    data object Main : Screen
    data class Setup(val flow: Flow) : Screen
    data object Processing : Screen
    data object History : Screen
    data object Settings : Screen
}

@Composable
private fun App(vm: BackupViewModel) {
    val context = LocalContext.current
    var screen by remember { mutableStateOf<Screen>(if (vm.running) Screen.Processing else Screen.Main) }
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var pendingFlow by rememberSaveable { mutableStateOf<Flow?>(null) }
    var grantVersion by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }

    fun startWith(flow: Flow, token: String) {
        if (vm.startJob(flow, token)) screen = Screen.Processing
    }

    val grantLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val flow = pendingFlow
        pendingFlow = null
        val token = result.data?.getStringExtra("grant")
        if (result.resultCode == Activity.RESULT_OK && token != null) {
            Grants.store(context, token)
            grantVersion++
            if (flow != null) startWith(flow, token)
        } else {
            notice = "Broker did not issue a grant. If no dialog appeared, check Broker > Settings > " +
                "Signed grants > Log for the reason."
        }
    }

    fun begin(flow: Flow) {
        if (vm.archiveOperationBusy) return
        val scope = if (flow == Flow.BACKUP) GrantToken.SCOPE_BACKUP else GrantToken.SCOPE_RESTORE
        // A session covers both; otherwise backups reuse a grant that is still good and restores ask
        val existing = Grants.current(context, scope)
        if (existing != null) startWith(flow, existing)
        else {
            pendingFlow = flow
            if (!Grants.brokerInstalled(context)) notice = "Broker is not installed, so no grant can be issued."
            else grantLauncher.launch(Grants.requestIntent(scope, standing = false))
        }
    }

    val endLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    fun startSession(minutes: Int) {
        pendingFlow = null
        if (!Grants.brokerInstalled(context)) notice = "Broker is not installed, so no grant can be issued."
        else grantLauncher.launch(Grants.sessionIntent(minutes))
    }

    fun endSession() {
        Grants.endSessionIntent(context)?.let { endLauncher.launch(it) }
        Grants.forgetSession(context)
        grantVersion++
    }

    // The share folder: Android's folder picker, where each share saved in Network shares is a place in the drawer.
    // (Only the picker may list another app's document roots, so it can't be opened on a share directly.)
    val sharePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.chooseShare(uri) { problem -> if (problem != null) notice = problem }
    }
    fun chooseShare() {
        runCatching { sharePicker.launch(null) }
            .onFailure { notice = "No folder picker is available on this phone." }
    }

    BackHandler(enabled = !(screen == Screen.Main && tab == Tab.HOME && vm.selectedArchives.isEmpty()) &&
        !(screen == Screen.Processing && vm.running)) {
        screen = when (val s = screen) {
            Screen.Main -> {
                if (tab == Tab.BACKUPS && vm.selectedArchives.isNotEmpty()) vm.selectedArchives.clear() else tab = Tab.HOME
                Screen.Main
            }
            is Screen.Setup -> Screen.Main
            else -> Screen.Main
        }
    }

    notice?.let { text ->
        PlaitMessageDialog(text, { notice = null })
    }

    val actions = MainActions(
        onTab = { tab = it; vm.query = "" },
        onSettings = { screen = Screen.Settings },
        onHistory = { screen = Screen.History },
        onBackUp = { vm.phoneDataList = false; vm.measureSelection(Flow.BACKUP); screen = Screen.Setup(Flow.BACKUP) },
        onRestore = { vm.measureSelection(Flow.RESTORE); screen = Screen.Setup(Flow.RESTORE) },
        onCopy = { if (vm.startCopy()) screen = Screen.Processing },
        onChooseShare = ::chooseShare,
        onStartSession = ::startSession,
        onEndSession = ::endSession,
    )

    when (val s = screen) {
        Screen.Main -> MainScreen(vm, tab, grantVersion, actions)
        is Screen.Setup -> SetupScreen(vm, s.flow, onBack = { screen = Screen.Main }, onContinue = { begin(s.flow) })
        Screen.Processing -> ProcessingScreen(vm, onDone = { screen = Screen.Main })
        Screen.History -> HistoryScreen(vm, onBack = { screen = Screen.Main })
        Screen.Settings -> SettingsScreen(
            vm, grantVersion,
            onBack = { screen = Screen.Main },
            onStandingGrant = {
                pendingFlow = null
                grantLauncher.launch(Grants.requestIntent(GrantToken.SCOPE_BACKUP, standing = true))
            },
            onChooseShare = ::chooseShare,
        )
    }
}
