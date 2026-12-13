package app.plait.broker.server;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;

/**
 * {@code plait-capture INTERFACE [SNAPLEN]}: the packets on one network interface as a pcap stream, until the process
 * is destroyed. Every app's traffic is in it, so only PlaitOS's own apps may ask (Scan), each capture is logged, and
 * revoking the app ends one that is running. The packets are read by a system helper in a sandbox of its own
 * (vendor/plait/capture); the Broker is the helper's only client and passes its bytes on unread.
 */
final class Capture {
    private Capture() {
    }

    static final String SOCKET = "/dev/socket/plait_capture";
    static final String USAGE = "usage: plait-capture INTERFACE [SNAPLEN]";

    /** Interface names as Linux has them, without anything a line-based protocol could trip over. */
    private static final Pattern INTERFACE = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.-]{0,14}");
    private static final int MIN_SNAPLEN = 64;
    private static final int MAX_SNAPLEN = 262_144;

    static boolean available() {
        return new File(SOCKET).exists();
    }

    /** The helper's request line, or null if the command is not one. */
    static String request(String[] cmd) {
        if (cmd.length < 2 || cmd.length > 3 || cmd[1] == null || !INTERFACE.matcher(cmd[1]).matches()) return null;
        int snaplen = MAX_SNAPLEN;
        if (cmd.length == 3) {
            try {
                snaplen = Integer.parseInt(cmd[2]);
            } catch (NumberFormatException e) {
                return null;
            }
            if (snaplen < MIN_SNAPLEN || snaplen > MAX_SNAPLEN) return null;
        }
        return "capture " + cmd[1] + " " + snaplen + "\n";
    }

    static Process start(String request) throws IOException {
        LocalSocket socket = new LocalSocket();
        try {
            socket.connect(new LocalSocketAddress(SOCKET, LocalSocketAddress.Namespace.FILESYSTEM));
            socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
            return new Running(socket);
        } catch (IOException e) {
            socket.close();
            throw e;
        }
    }

    /** The connection as a process: its output is the pcap stream, and destroying it ends the capture. */
    private static final class Running extends Process {
        private final LocalSocket socket;
        private final InputStream in;
        private final CountDownLatch ended = new CountDownLatch(1);

        Running(LocalSocket socket) throws IOException {
            this.socket = socket;
            InputStream stream = socket.getInputStream();
            this.in = new InputStream() {
                @Override
                public int read() throws IOException {
                    byte[] one = new byte[1];
                    return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
                }

                @Override
                public int read(byte[] b, int off, int len) throws IOException {
                    int n;
                    try {
                        n = stream.read(b, off, len);
                    } catch (IOException e) {
                        if (ended.getCount() > 0) throw e;
                        n = -1; // destroyed under it
                    }
                    if (n < 0) destroy();
                    return n;
                }

                @Override
                public void close() {
                    destroy();
                }
            };
        }

        @Override
        public OutputStream getOutputStream() {
            return OutputStream.nullOutputStream();
        }

        @Override
        public InputStream getInputStream() {
            return in;
        }

        @Override
        public InputStream getErrorStream() {
            return new ByteArrayInputStream(new byte[0]);
        }

        @Override
        public int waitFor() throws InterruptedException {
            ended.await();
            return 0;
        }

        @Override
        public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException {
            return ended.await(timeout, unit);
        }

        @Override
        public int exitValue() {
            if (ended.getCount() > 0) throw new IllegalThreadStateException("still capturing");
            return 0;
        }

        @Override
        public boolean isAlive() {
            return ended.getCount() > 0;
        }

        @Override
        public void destroy() {
            ended.countDown();
            try {
                socket.shutdownInput();
            } catch (IOException ignored) {
                // Already closed
            }
            try {
                socket.close();
            } catch (IOException ignored) {
                // Already closed
            }
        }

        @Override
        public Process destroyForcibly() {
            destroy();
            return this;
        }
    }
}
