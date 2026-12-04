package app.plait.broker.server;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;

import org.junit.Test;

import app.plait.broker.server.Classifier.Gate;
import app.plait.broker.server.Classifier.Tier;

/** Android's wrapper scripts and tools must not reach what their cmd/binder form keeps behind a gate. */
public class WrapperToolsTest {
    private static final Classifier.Apps APPS = new Classifier.Apps() {
        @Override public boolean installedBy(String pkg, String installer) { return false; }
        @Override public boolean sameSigner(String pkg, String other) { return false; }
        @Override public String packageOfUid(int uid) { return null; }
        @Override public String providerOwner(String authority) { return null; }
    };

    private static Classifier.Decision of(String... argv) {
        return Classifier.command(Arrays.asList(argv), "com.example.me", APPS);
    }

    private static void gated(Gate gate, String... argv) {
        Classifier.Decision d = of(argv);
        assertEquals(String.join(" ", argv), Tier.GATED, d.tier);
        assertEquals(String.join(" ", argv), gate, d.gate);
    }

    private static void normal(String... argv) {
        assertEquals(String.join(" ", argv), Tier.NORMAL, of(argv).tier);
    }

    @Test
    public void deviceConfigScriptIsGatedLikeCmdDeviceConfig() {
        gated(Gate.SYSTEM, "cmd", "device_config", "put", "device_idle", "idle_to", "1800000");
        gated(Gate.SYSTEM, "device_config", "put", "device_idle", "idle_to", "1800000");
        gated(Gate.SYSTEM, "device_config", "delete", "device_idle", "idle_to");
        gated(Gate.SYSTEM, "device_config", "set_sync_disabled_for_tests", "persistent");
        gated(Gate.SYSTEM, "/system/bin/device_config", "put", "x", "y", "z");
    }

    @Test
    public void svcRebootAndUsbAreGated() {
        gated(Gate.SYSTEM, "svc", "power", "reboot");
        gated(Gate.SYSTEM, "svc", "power", "shutdown");
        gated(Gate.SECURITY, "svc", "usb", "setFunctions", "mtp");
        gated(Gate.SECURITY, "svc", "usb", "resetUsbGadget");
        normal("svc", "usb", "getFunctions");
        normal("svc", "power", "stayon", "true");
        normal("svc", "wifi", "disable");
        normal("svc", "data", "enable");
        normal("svc");
    }
}
