package app.plait.broker.server;

import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;

import android.system.OsConstants;
import android.system.StructTimeval;

import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.FileReader;
import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Connections from a reserved port (600-1023), which NFS servers accept by default ("secure" exports): only root, or a
 * process holding CAP_NET_BIND_SERVICE, may bind one. init gives the Broker that capability (plait_broker.rc); the
 * Broker hands the connected socket to the PlaitOS app that asked, which speaks the protocol itself.
 */
final class ReservedPorts {
    private ReservedPorts() {
    }

    private static final int PR_CAP_AMBIENT = 47;
    private static final int PR_CAP_AMBIENT_CLEAR_ALL = 4;
    private static final int CAP_NET_BIND_SERVICE = 10;

    /**
     * init passes the capability on as an ambient one, which every program the Broker runs would inherit. Cleared at
     * start: the Broker keeps it (it stays permitted and effective here), the commands it runs for apps don't get it.
     */
    static void keepToSelf() {
        try {
            Os.prctl(PR_CAP_AMBIENT, PR_CAP_AMBIENT_CLEAR_ALL, 0, 0, 0);
        } catch (ErrnoException e) {
            // A kernel without ambient capabilities: then there was nothing to inherit either
        }
    }

    /** Whether this process may bind reserved ports (CapEff has CAP_NET_BIND_SERVICE). */
    static boolean available() {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/status"))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (line.startsWith("CapEff:")) {
                    long caps = Long.parseUnsignedLong(line.substring(7).trim(), 16);
                    return (caps & (1L << CAP_NET_BIND_SERVICE)) != 0;
                }
            }
        } catch (IOException | NumberFormatException e) {
            // unknown: try anyway
        }
        return false;
    }

    /** Connects to host:port from a free reserved port; the caller owns the returned descriptor. */
    static ParcelFileDescriptor connect(String host, int port, int timeoutMs) throws IOException {
        InetAddress address = InetAddress.getByName(host);
        boolean v6 = address instanceof Inet6Address;
        InetAddress any = InetAddress.getByName(v6 ? "::" : "0.0.0.0");
        int start = ThreadLocalRandom.current().nextInt(424);
        for (int i = 0; i < 424; i++) {
            int local = 600 + (start + i) % 424;
            FileDescriptor fd = null;
            try {
                fd = Os.socket(v6 ? OsConstants.AF_INET6 : OsConstants.AF_INET, OsConstants.SOCK_STREAM, OsConstants.IPPROTO_TCP);
                try {
                    Os.bind(fd, any, local);
                } catch (ErrnoException e) {
                    if (e.errno == OsConstants.EADDRINUSE) continue;
                    if (e.errno == OsConstants.EACCES) {
                        throw new IOException("the Broker may not bind reserved ports (no CAP_NET_BIND_SERVICE)");
                    }
                    throw e.rethrowAsIOException();
                }
                // On Linux the send timeout also bounds connect()
                StructTimeval timeout = StructTimeval.fromMillis(timeoutMs);
                Os.setsockoptTimeval(fd, OsConstants.SOL_SOCKET, OsConstants.SO_SNDTIMEO, timeout);
                Os.setsockoptInt(fd, OsConstants.IPPROTO_TCP, OsConstants.TCP_NODELAY, 1);
                Os.setsockoptInt(fd, OsConstants.SOL_SOCKET, OsConstants.SO_KEEPALIVE, 1);
                try {
                    Os.connect(fd, address, port);
                } catch (ErrnoException e) {
                    if (e.errno == OsConstants.EADDRNOTAVAIL || e.errno == OsConstants.EADDRINUSE) continue;
                    throw e.rethrowAsIOException();
                }
                Os.setsockoptTimeval(fd, OsConstants.SOL_SOCKET, OsConstants.SO_SNDTIMEO, StructTimeval.fromMillis(0));
                return ParcelFileDescriptor.dup(fd);
            } catch (ErrnoException e) {
                throw e.rethrowAsIOException();
            } finally {
                if (fd != null) {
                    try {
                        Os.close(fd);
                    } catch (ErrnoException ignored) {
                    }
                }
            }
        }
        throw new IOException("no reserved port is free");
    }
}
