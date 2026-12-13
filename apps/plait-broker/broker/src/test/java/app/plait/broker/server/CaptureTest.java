package app.plait.broker.server;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class CaptureTest {
    private static String request(String... args) {
        String[] cmd = new String[args.length + 1];
        cmd[0] = "plait-capture";
        System.arraycopy(args, 0, cmd, 1, args.length);
        return Capture.request(cmd);
    }

    @Test
    public void interfaceAndSnaplen() {
        assertEquals("capture wlan0 262144\n", request("wlan0"));
        assertEquals("capture rmnet16 128\n", request("rmnet16", "128"));
        assertEquals("capture v4-rmnet16 262144\n", request("v4-rmnet16"));
    }

    @Test
    public void nothingElseReachesTheHelper() {
        assertNull(request());
        assertNull(request("wlan0\ncapture lo"));
        assertNull(request("wlan0 128"));
        assertNull(request("../wlan0"));
        assertNull(request("-wlan0"));
        assertNull(request("a-name-over-15-ch"));
        assertNull(request(""));
        assertNull(request("wlan0", "10"));
        assertNull(request("wlan0", "999999"));
        assertNull(request("wlan0", "many"));
        assertNull(request("wlan0", "128", "extra"));
    }
}
