package app.plait.broker.server;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;

import org.junit.Test;

import app.plait.broker.server.Classifier.Gate;
import app.plait.broker.server.Classifier.Scope;
import app.plait.broker.server.Classifier.Tier;

public class ClassifierTest {
    private static final String ME = "com.example.me";

    private static final Classifier.Apps APPS = new Classifier.Apps() {
        @Override
        public boolean installedBy(String pkg, String installer) {
            return pkg.equals("com.example.patched") && installer.equals(ME);
        }

        @Override
        public boolean sameSigner(String pkg, String other) {
            return pkg.equals("com.example.me.overlay") && other.equals(ME);
        }

        @Override
        public String packageOfUid(int uid) {
            return uid == 10123 ? "com.other" : uid == 10100 ? ME : null;
        }

        @Override
        public String providerOwner(String authority) {
            return authority.equals("com.other.files") ? "com.other" : authority.equals("com.example.me.data") ? ME : null;
        }
    };

    private static Classifier.Decision of(String... argv) {
        return Classifier.command(Arrays.asList(argv), ME, APPS);
    }

    private static void tier(Tier tier, String... argv) {
        assertEquals(String.join(" ", argv), tier, of(argv).tier);
    }

    private static void scoped(Scope scope, String target, String... argv) {
        Classifier.Decision d = of(argv);
        assertEquals(String.join(" ", argv), Tier.SCOPED, d.tier);
        assertEquals(scope, d.scope);
        assertEquals(target, d.target);
        assertEquals(scope.id() + " " + target, d.key);
    }

    private static void gated(Gate gate, String... argv) {
        Classifier.Decision d = of(argv);
        assertEquals(String.join(" ", argv), Tier.GATED, d.tier);
        assertEquals(gate, d.gate);
    }

    @Test
    public void actingOnItselfIsNormal() {
        tier(Tier.NORMAL, "pm", "revoke", ME, "android.permission.CAMERA");
        tier(Tier.NORMAL, "pm", "disable-user", "--user", "0", ME);
        tier(Tier.NORMAL, "cmd", "package", "clear", ME);
        tier(Tier.NORMAL, "appops", "set", ME, "SYSTEM_ALERT_WINDOW", "ignore");
        tier(Tier.NORMAL, "appops", "set", "10100", "RUN_IN_BACKGROUND", "ignore");
        tier(Tier.NORMAL, "am", "force-stop", ME);
        tier(Tier.NORMAL, "am", "start", "-n", ME + "/.Main");
        tier(Tier.NORMAL, "content", "query", "--uri", "content://com.example.me.data/items");
        tier(Tier.NORMAL, "ls", "/sdcard/Android/data/" + ME + "/files");
    }

    @Test
    public void actingOnAnotherAppIsScopedToThatApp() {
        scoped(Scope.PERMISSIONS, "com.other", "pm", "grant", "com.other", "android.permission.CAMERA");
        scoped(Scope.PERMISSIONS, "com.other", "pm", "revoke", "com.other", "android.permission.CAMERA");
        scoped(Scope.PERMISSIONS, "com.other", "appops", "set", "com.other", "CAMERA", "ignore");
        scoped(Scope.PERMISSIONS, "com.other", "cmd", "appops", "set", "--uid", "10123", "CAMERA", "ignore");
        scoped(Scope.FREEZE, "com.other", "pm", "disable-user", "--user", "0", "com.other");
        scoped(Scope.FREEZE, "com.other", "pm", "disable", "com.other/.SomeReceiver");
        scoped(Scope.FREEZE, "com.other", "pm", "suspend", "com.other");
        scoped(Scope.FREEZE, "com.other", "pm", "install-existing", "com.other");
        scoped(Scope.CLEAR, "com.other", "pm", "clear", "com.other");
        scoped(Scope.UNINSTALL, "com.other", "pm", "uninstall", "--user", "0", "com.other");
        scoped(Scope.STOP, "com.other", "am", "force-stop", "com.other");
        scoped(Scope.STOP, "com.other", "cmd", "activity", "kill", "com.other");
        scoped(Scope.COMPONENTS, "com.other", "am", "startservice", "-n", "com.other/.Sync");
        scoped(Scope.PROVIDERS, "com.other", "content", "query", "--uri", "content://com.other.files/x");
        scoped(Scope.FILES, "com.other", "ls", "/sdcard/Android/data/com.other/files");
        scoped(Scope.FILES, "com.other", "rm", "-rf", "/storage/emulated/0/Android/obb/com.other");
        scoped(Scope.FILES, "com.other", "cat", "/storage/emulated/0/Android/data/" + ME + "/../com.other/secret");
    }

    @Test
    public void uninstallingWhatItInstalledIsAsked() {
        Classifier.Decision d = of("pm", "uninstall", "com.example.patched");
        assertEquals(Tier.ASK, d.tier);
        assertEquals("uninstall com.example.patched", d.key);
    }

    @Test
    public void deviceWideAndPrivacyItemsAreAsked() {
        tier(Tier.ASK, "logcat", "-d");
        tier(Tier.ASK, "dumpsys", "package");
        tier(Tier.ASK, "dumpsys");
        tier(Tier.ASK, "settings", "get", "secure", "android_id");
        tier(Tier.ASK, "settings", "put", "global", "window_animation_scale", "0.5");
        tier(Tier.ASK, "cmd", "overlay", "enable", "com.example.me.overlay");
        tier(Tier.NORMAL, "dumpsys", "battery");
        tier(Tier.NORMAL, "settings", "get", "global", "airplane_mode_on");
    }

    @Test
    public void powerfulFunctionsWithoutATargetAreGated() {
        gated(Gate.INPUT, "input", "tap", "100", "200");
        gated(Gate.INPUT, "cmd", "input", "keyevent", "3");
        gated(Gate.SCREEN, "screencap", "-p", "/sdcard/x.png");
        gated(Gate.SCREEN, "uiautomator", "dump");
        gated(Gate.ROLES, "cmd", "role", "add-role-holder", "android.app.role.SMS", "com.other");
        gated(Gate.ROLES, "cmd", "notification", "allow_listener", "com.other/.L");
        gated(Gate.ROLES, "ime", "set", "com.other/.Ime");
        gated(Gate.ROLES, "pm", "set-home-activity", "com.other");
        gated(Gate.SECURITY, "settings", "put", "secure", "enabled_accessibility_services", "com.other/.A");
        gated(Gate.SECURITY, "settings", "put", "global", "adb_enabled", "1");
        gated(Gate.SECURITY, "settings", "put", "global", "package_verifier_enable", "0");
        gated(Gate.SECURITY, "dpm", "set-active-admin", "com.other/.Admin");
        gated(Gate.SECURITY, "content", "call", "--uri", "content://settings/secure", "--method", "PUT_secure");
        gated(Gate.BACKUP, "bmgr", "backupnow", "com.other");
        gated(Gate.BINDER, "service", "call", "package", "5");
        gated(Gate.USERS, "pm", "create-user", "x");
        gated(Gate.SYSTEM, "pm", "set-installer", "com.other", "com.android.vending");
        gated(Gate.SYSTEM, "cmd", "overlay", "enable", "com.other.overlay");
    }

    @Test
    public void hiddenExecutionIsNever() {
        tier(Tier.NEVER, "env", "input", "tap", "1", "1");
        tier(Tier.NEVER, "nohup", "id");
        tier(Tier.NEVER, "app_process", "/system/bin", "com.example.Main");
        tier(Tier.NEVER, "run-as", "com.other", "ls");
        tier(Tier.NEVER, "find", "/sdcard", "-exec", "rm", "{}", ";");
        tier(Tier.NEVER, "am", "instrument", "com.other/.Runner");
        tier(Tier.NEVER, "am", "broadcast", "-a", "android.intent.action.BOOT_COMPLETED");
        tier(Tier.NEVER, "pm", "install", "-g", "/sdcard/a.apk");
        tier(Tier.NEVER, "content", "query", "--uri", "content://nobody.owns.this");
    }

    @Test
    public void toyboxAppletsAreClassifiedAsThemselves() {
        gated(Gate.INPUT, "toybox", "input", "tap", "1", "1");
        scoped(Scope.FILES, "com.other", "toybox", "ls", "/sdcard/Android/data/com.other");
    }

    @Test
    public void givingItselfMoreIsAsked() {
        Classifier.Decision d = of("pm", "grant", ME, "android.permission.WRITE_SECURE_SETTINGS");
        assertEquals(Tier.ASK, d.tier);
        assertEquals("grant itself android.permission.WRITE_SECURE_SETTINGS", d.key);
        tier(Tier.ASK, "pm", "grant", "--all-permissions", ME);
        tier(Tier.ASK, "cmd", "package", "grant", ME, "android.permission.CAMERA");
        tier(Tier.ASK, "appops", "set", ME, "SYSTEM_ALERT_WINDOW", "allow");
        tier(Tier.ASK, "appops", "set", "--uid", "10100", "MANAGE_EXTERNAL_STORAGE", "allow");
        tier(Tier.ASK, "appops", "reset", ME);
        gated(Gate.SCREEN, "appops", "set", ME, "PROJECT_MEDIA", "allow");
        gated(Gate.SECURITY, "appops", "set", ME, "ACCESS_RESTRICTED_SETTINGS", "allow");
        tier(Tier.NEVER, "appops", "set", "--mystery", ME, "CAMERA", "allow");
    }

    @Test
    public void optionsAreReadTheWayTheToolsReadThem() {
        // cmd -w only waits for the service
        gated(Gate.INPUT, "cmd", "-w", "input", "tap", "1", "1");
        scoped(Scope.PERMISSIONS, "com.other", "cmd", "-w", "package", "grant", "com.other", "android.permission.CAMERA");
        gated(Gate.SECURITY, "cmd", "-w", "settings", "put", "secure", "enabled_accessibility_services", "com.other/.A");
        tier(Tier.NEVER, "cmd", "-x", "package", "list");
        // the last -n / --uri wins in am and content
        tier(Tier.NEVER, "am", "start", "-n", ME + "/.Main", "-n", "com.other/.Evil");
        tier(Tier.NEVER, "am", "start", "-n", ME + "/.Main", "intent:#Intent;component=com.other/.Evil;end");
        tier(Tier.NEVER, "content", "query", "--uri", "content://com.example.me.data/x", "--uri", "content://com.other.files/x");
        // values of options are not the target
        scoped(Scope.UNINSTALL, "com.other", "pm", "uninstall", "--versionCode", ME, "com.other");
        scoped(Scope.FREEZE, "com.other", "pm", "suspend", "--dialogMessage", ME, "com.other");
        scoped(Scope.FREEZE, "com.other", "pm", "suspend", ME, "com.other");
        tier(Tier.NEVER, "pm", "clear", "--mystery", ME);
        tier(Tier.NEVER, "am", "force-stop", ME, "com.other");
        // other users and profiles
        tier(Tier.NEVER, "pm", "clear", "--user", "10", ME);
        tier(Tier.NEVER, "am", "start", "--user", "all", "-n", ME + "/.Main");
        tier(Tier.NORMAL, "am", "start", "--user", "current", "-n", ME + "/.Main");
    }

    @Test
    public void sharedStorageIsFoundEveryWayItCanBeNamed() {
        scoped(Scope.FILES, "com.other", "dd", "if=/sdcard/Android/data/com.other/files/x");
        scoped(Scope.FILES, "com.other", "tar", "--directory=/sdcard/Android/data/com.other");
        scoped(Scope.FILES, "com.other", "tar", "-C/sdcard/Android/obb/com.other");
        assertEquals("com.other", Classifier.command(Arrays.asList("cat", "Android/data/com.other/f"), "/sdcard", ME, APPS).target);
        assertEquals("com.other", Classifier.command(Arrays.asList("ls"), "/sdcard/Android/data/com.other", ME, APPS).target);
        scoped(Scope.FILES, "com.other", "cat", "/sdcard/ANDROID/DATA/com.other/f");
        scoped(Scope.FILES, "com.other", "ls", "/mnt/androidwritable/0/emulated/0/Android/data/com.other");
        tier(Tier.NORMAL, "ls", "/sdcard/android/data/" + ME);
    }

    @Test
    public void theBrokersOwnFilesAreOffLimits() {
        tier(Tier.NEVER, "cp", "/sdcard/p.json", "/data/user_de/0/com.android.shell/plait-broker.json.bak");
        tier(Tier.NEVER, "dd", "of=/data/plait/hosts");
        tier(Tier.NEVER, "tee", "/data/plait/../plait/hosts");
        tier(Tier.NEVER, "rm", "/data/local/tmp/plait/su.sock");
        tier(Tier.NEVER, "ln", "-s", "/data/plait", "/data/local/tmp/x");
        tier(Tier.NEVER, "cat", "/proc/1/root/data/plait/hosts");
        // The packet capture helper's socket: only plait-capture reaches it
        tier(Tier.NEVER, "nc", "-U", "/dev/socket/plait_capture");
        tier(Tier.NEVER, "nc", "/dev/socket/plait_capture");
        assertEquals(Tier.NEVER, Classifier.command(Arrays.asList("nc", "-U", "plait_capture"), "/dev/socket", ME, APPS).tier);
        assertEquals(Tier.NEVER, Classifier.command(Arrays.asList("nc", "-U", "socket/plait_capture"), "/dev", ME, APPS).tier);
        assertEquals(Tier.NEVER, Classifier.command(Arrays.asList("tee", "hosts"), "/data/plait", ME, APPS).tier);
        tier(Tier.NORMAL, "cat", "/data/local/tmp/other");
    }

    @Test
    public void unknownServicesAreUnlisted() {
        Classifier.Decision d = of("cmd", "clipboard", "get");
        assertEquals(Tier.NORMAL, d.tier);
        assertEquals(true, d.unlisted);
        assertEquals("cmd clipboard", d.askInstead().key);
        assertEquals(false, of("cmd", "wifi", "status").unlisted);
        gated(Gate.SECURITY, "cmd", "sensor_privacy", "disable", "0", "camera");
    }

    /** The install commands real installer apps send through Shizuku (read from their source), as the calling app. */
    @Test
    public void auroraShizukuSessionUsesCallerAttribution() throws Exec.Refused {
        String aurora = "com.aurora.store";
        Exec.Command requested = Exec.parse(new String[] {
                "pm", "install-create", "-i", "com.android.vending", "--user", "0", "-r", "-S", "8192"
        }, name -> "/system/bin/" + name);
        Exec.Command accepted = Exec.normalizeAuroraInstall(requested, aurora);
        assertEquals("com.android.vending", requested.argv.get(3));
        assertEquals(aurora, accepted.execArgv()[3]);
        assertEquals(Tier.INSTALL, Classifier.command(accepted.argv, aurora, APPS).tier);
        for (String[] args : new String[][] {
                {"pm", "install-write", "-S", "8192", "42", "base.apk", "-"},
                {"pm", "install-write", "-S", "8192", "42", "split_config.arm64_v8a.apk", "-"},
                {"pm", "install-commit", "42"},
                {"pm", "install-abandon", "42"}
        }) {
            Exec.Command followUp = Exec.parse(args, name -> "/system/bin/" + name);
            assertEquals(followUp.argv, Exec.normalizeAuroraInstall(followUp, aurora).argv);
            assertEquals(Tier.INSTALL, Classifier.command(followUp.argv, aurora, APPS).tier);
        }
        assertEquals(Tier.NEVER, Classifier.command(
                Exec.normalizeAuroraInstall(requested, ME).argv, ME, APPS).tier);
        requested.argv.set(5, "10");
        assertEquals(Tier.NEVER, Classifier.command(
                Exec.normalizeAuroraInstall(requested, aurora).argv, aurora, APPS).tier);
    }

    @Test
    public void installerAppsCommandsAreInstalls() {
        // Droid-ify
        tier(Tier.INSTALL, "pm", "install-create", "--user", "current", "-i", ME, "-S", "8077668");
        tier(Tier.INSTALL, "pm", "install-create", "-i", ME, "-S", "8077668");
        tier(Tier.INSTALL, "pm", "install-write", "-S", "8077668", "12345", "base", "-");
        tier(Tier.INSTALL, "pm", "install-commit", "12345");
        tier(Tier.INSTALL, "pm", "install-abandon", "12345");
        // Neo Store and others: replace, the user by number, the install reason "user"
        tier(Tier.INSTALL, "pm", "install-create", "-i", ME, "--user", "0", "--install-reason", "4", "-r", "-S", "100");
        tier(Tier.INSTALL, "pm", "install-create", "-r", "--user", "0");
        tier(Tier.INSTALL, "pm", "install-write", "-S", "100", "7", "split_config.apk", "/data/local/tmp/split.apk");
        tier(Tier.INSTALL, "pm", "install", "-i", ME, "-r", "/data/local/tmp/a.apk");
        tier(Tier.INSTALL, "cmd", "package", "install-create", "--user", "current", "-i", ME, "-S", "1");
    }

    /** What an installer app must not be able to do stays refused, in every spelling of the allowed options. */
    @Test
    public void installOptionsThatStayShellOnly() {
        tier(Tier.NEVER, "pm", "install-create", "-i", "com.android.vending", "-S", "1");   // another app as the installer
        tier(Tier.NEVER, "pm", "install-create", "-i");                                       // no value
        tier(Tier.NEVER, "pm", "install-create", "--user", "10", "-S", "1");                  // another user
        tier(Tier.NEVER, "pm", "install-create", "--user", "all", "-S", "1");
        tier(Tier.NEVER, "pm", "install-create", "--user");
        tier(Tier.NEVER, "pm", "install-create", "--install-reason", "2", "-S", "1");         // device restore
        tier(Tier.NEVER, "pm", "install-create", "-d", "-S", "1");                            // downgrade
        tier(Tier.NEVER, "pm", "install-create", "-t", "-S", "1");                            // test-only
        tier(Tier.NEVER, "pm", "install-create", "--bypass-low-target-sdk-block", "-S", "1");
        tier(Tier.NEVER, "pm", "install-create", "-g", "-S", "1");                            // grant everything
        tier(Tier.NEVER, "pm", "install-create", "--user", "current", "-i", ME, "-g");        // allowed ones do not excuse a refused one
    }

    @Test
    public void installsAndOrdinaryCommands() {
        tier(Tier.INSTALL, "pm", "install", "-r", "/data/local/tmp/a.apk");
        tier(Tier.NORMAL, "ip", "neigh", "show");
        tier(Tier.NORMAL, "pm", "list", "packages", "-3");
        tier(Tier.NORMAL, "cmd", "wifi", "status");
        tier(Tier.NORMAL, "wm", "density");
    }
}
