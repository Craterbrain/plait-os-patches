package app.plait.broker.server;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * {@code plait-tunnels ...}: PlaitOS's system tunnels (vendor/plait/tunnels), Tailscale and WireGuard run by the
 * system's plait-tunnels daemon rather than as an Android VPN. The broker is its only client: it writes the daemon's
 * control files in /data/plait/tunnels (a protected path no ordinary command may touch) and runs the tailscale CLI
 * against the daemon's tailscaled. Asked once per app ("tunnels").
 *
 * <pre>
 * plait-tunnels status                     daemon status, wanted state and Tailscale's status (JSON)
 * plait-tunnels tailscale on|off           run tailscaled or stop it
 * plait-tunnels tailscale up --accept-routes --timeout=Ns | down | logout | status --json
 *                                          the tailscale CLI, in exactly these forms: its other options can read
 *                                          files or pick another control server, which an app must not reach here
 * plait-tunnels wg list | get NAME | put NAME (config on stdin) | delete NAME | up NAME | down NAME
 * </pre>
 */
final class Tunnels {
    private Tunnels() {
    }

    static final File DIR = new File("/data/plait/tunnels");
    private static final File DESIRED = new File(DIR, "desired.json");
    private static final File STATUS = new File(DIR, "status.json");
    private static final File WG = new File(DIR, "wireguard");
    private static final String SOCKET = new File(DIR, "tailscaled.sock").getPath();
    /** tailscaled has the CLI linked in; TS_BE_CLI=1 runs it as the client (no "tailscale" symlink: Soong doesn't install one for a prebuilt). */
    private static final String CLI = "/system_ext/bin/tailscaled";
    /** Tunnel names: what WireGuard's Android app allows, and safe as a file name. */
    private static final Pattern NAME = Pattern.compile("[a-zA-Z0-9_=+.-]{1,15}");
    /** The tailscale CLI calls an app may make, exactly (Shield's); "N" stands for a timeout of 1-30 seconds. */
    private static final Pattern TAILSCALE_CALLS = Pattern.compile(
            "up --accept-routes --timeout=(?:[1-9]|[12][0-9]|30)s|down|logout|status --json");
    private static final int MAX_CONFIG = 64 * 1024;

    static final String USAGE = "usage: plait-tunnels status | tailscale on|off|SUBCOMMAND ... | wg list|get|put|delete|up|down NAME";

    /** True when this ROM has the daemon (not a test phone running the broker as a Magisk module). */
    static boolean available() {
        return DIR.isDirectory() && new File(CLI).exists();
    }

    /** A short description for the audit log and the consent question. */
    static String describe(String[] cmd) {
        return String.join(" ", Arrays.asList(cmd).subList(1, Math.min(cmd.length, 4)));
    }

    /**
     * Runs one command. Returns a process: a real one for the tailscale CLI, else one that has already finished (or,
     * for {@code wg put}, finishes when the app closes stdin).
     */
    static Process run(String[] cmd) throws IOException {
        if (cmd.length < 2) return done(2, "", USAGE);
        switch (cmd[1]) {
            case "status":
                return done(0, status().toString() + "\n", "");
            case "tailscale":
                return tailscale(cmd);
            case "wg":
                return wg(cmd);
            default:
                return done(2, "", USAGE);
        }
    }

    // ------------------------------------------------------------------ desired state

    private static synchronized JsonObject desired() {
        try {
            JsonElement e = JsonParser.parseString(new String(Files.readAllBytes(DESIRED.toPath()), StandardCharsets.UTF_8));
            if (e.isJsonObject()) return e.getAsJsonObject();
        } catch (Exception ignored) {
        }
        JsonObject o = new JsonObject();
        o.addProperty("tailscale", false);
        o.add("wireguard", new JsonArray());
        return o;
    }

    private static final java.util.Set<java.nio.file.attribute.PosixFilePermission> GROUP_READABLE =
            java.nio.file.attribute.PosixFilePermissions.fromString("rw-r-----");

    private static synchronized void setDesired(Boolean tailscale, String wgName, Boolean wgUp) throws IOException {
        JsonObject d = desired();
        if (tailscale != null) d.addProperty("tailscale", tailscale);
        if (wgName != null) {
            Set<String> names = new TreeSet<>();
            JsonArray old = d.has("wireguard") && d.get("wireguard").isJsonArray() ? d.getAsJsonArray("wireguard") : new JsonArray();
            for (JsonElement e : old) names.add(e.getAsString());
            if (Boolean.TRUE.equals(wgUp)) names.add(wgName);
            else names.remove(wgName);
            JsonArray a = new JsonArray();
            for (String n : names) a.add(n);
            d.add("wireguard", a);
        }
        writeAtomically(DESIRED, d.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Writes [f] in one step, readable by its group: the shell group, which the daemon (root) is in, since it reads
     * these files without any DAC override. A unique temporary file, so concurrent writes never mix. The mode is set
     * with an explicit chmod: init starts the broker with umask 077, which strips the group bits from any mode given
     * at creation (the files came out 0600 and the daemon could not read them).
     */
    private static void writeAtomically(File f, byte[] data) throws IOException {
        java.nio.file.Path tmp = Files.createTempFile(f.getParentFile().toPath(), "." + f.getName(), ".tmp");
        try {
            Files.setPosixFilePermissions(tmp, GROUP_READABLE);
            Files.write(tmp, data);
            Files.move(tmp, f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    // ------------------------------------------------------------------ status

    /**
     * What an app with only the read-only "tunnel status" key sees: the daemon's own status (which tunnels are up,
     * whether one carries all traffic, handshakes, byte counts). No configs, no Tailscale peers.
     */
    static String summary() {
        JsonObject o = new JsonObject();
        JsonElement daemon = null;
        try {
            daemon = JsonParser.parseString(new String(Files.readAllBytes(STATUS.toPath()), StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
        o.add("daemon", daemon);
        return o + "\n";
    }

    private static JsonObject status() {
        JsonObject o = new JsonObject();
        o.add("desired", desired());
        JsonElement daemon = null;
        try {
            daemon = JsonParser.parseString(new String(Files.readAllBytes(STATUS.toPath()), StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
        o.add("daemon", daemon);
        JsonArray tunnels = new JsonArray();
        for (String n : wgNames()) tunnels.add(n);
        o.add("tunnels", tunnels);
        boolean tsRunning = daemon != null && daemon.isJsonObject() && daemon.getAsJsonObject().has("tailscale")
                && daemon.getAsJsonObject().getAsJsonObject("tailscale").get("running").getAsBoolean();
        if (tsRunning) {
            String out = cliOutput(5, "status", "--json");
            try {
                if (out != null) o.add("tailscale", JsonParser.parseString(out));
            } catch (Exception ignored) {
            }
        }
        return o;
    }

    /** Runs the tailscale CLI and returns its stdout, or null on failure or after [timeoutSeconds] at most. */
    private static String cliOutput(int timeoutSeconds, String... args) {
        Process p = null;
        try {
            p = cli(args).redirectError(new File("/dev/null")).start();
            p.getOutputStream().close();
            final Process proc = p;
            java.util.concurrent.CompletableFuture<byte[]> out = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try {
                    return proc.getInputStream().readAllBytes();
                } catch (IOException e) {
                    return null;
                }
            });
            byte[] b = out.get(timeoutSeconds, TimeUnit.SECONDS);
            if (!p.waitFor(1, TimeUnit.SECONDS) || p.exitValue() != 0 || b == null) return null;
            return new String(b, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        } finally {
            if (p != null) p.destroyForcibly();
        }
    }

    private static ProcessBuilder cli(String... args) {
        ProcessBuilder pb = new ProcessBuilder(cliArgv(args));
        pb.environment().put("TS_BE_CLI", "1");
        return pb;
    }

    private static List<String> cliArgv(String... args) {
        List<String> argv = new ArrayList<>();
        argv.add(CLI);
        argv.add("--socket=" + SOCKET);
        argv.addAll(Arrays.asList(args));
        return argv;
    }

    // ------------------------------------------------------------------ Tailscale

    private static Process tailscale(String[] cmd) throws IOException {
        if (cmd.length < 3) return done(2, "", USAGE);
        String sub = cmd[2];
        if (sub.equals("on") || sub.equals("off")) {
            setDesired(sub.equals("on"), null, null);
            return done(0, "", "");
        }
        String[] args = Arrays.copyOfRange(cmd, 2, cmd.length);
        if (!TAILSCALE_CALLS.matcher(String.join(" ", args)).matches()) {
            return done(2, "", "plait-tunnels: only tailscale up --accept-routes --timeout=Ns, down, logout and status --json");
        }
        return cli(args).start();
    }

    // ------------------------------------------------------------------ WireGuard

    private static List<String> wgNames() {
        List<String> names = new ArrayList<>();
        String[] files = WG.list();
        if (files != null) {
            for (String f : files) {
                if (f.endsWith(".conf") && NAME.matcher(f.substring(0, f.length() - 5)).matches()) {
                    names.add(f.substring(0, f.length() - 5));
                }
            }
        }
        names.sort(String::compareToIgnoreCase);
        return names;
    }

    private static Process wg(String[] cmd) throws IOException {
        if (cmd.length == 3 && cmd[2].equals("list")) return done(0, String.join("\n", wgNames()) + "\n", "");
        if (cmd.length != 4) return done(2, "", USAGE);
        String name = cmd[3];
        if (!NAME.matcher(name).matches()) return done(2, "", "plait-tunnels: tunnel names are 1-15 of a-z A-Z 0-9 _ = + . -");
        File conf = new File(WG, name + ".conf");
        switch (cmd[2]) {
            case "get":
                if (!conf.isFile()) return done(1, "", "plait-tunnels: no tunnel " + name);
                return done(0, new String(Files.readAllBytes(conf.toPath()), StandardCharsets.UTF_8), "");
            case "put":
                return fromStdin(text -> {
                    if (text.length() > MAX_CONFIG) return "config too large";
                    if (!text.contains("[Interface]") || !text.contains("[Peer]")) return "not a WireGuard config";
                    try {
                        // private keys: owner and the daemon's group (shell) only
                        writeAtomically(conf, text.getBytes(StandardCharsets.UTF_8));
                        return null;
                    } catch (IOException e) {
                        return e.getMessage();
                    }
                });
            case "delete":
                setDesired(null, name, false);
                Files.deleteIfExists(conf.toPath());
                return done(0, "", "");
            case "up":
                if (!conf.isFile()) return done(1, "", "plait-tunnels: no tunnel " + name);
                setDesired(null, name, true);
                return done(0, "", "");
            case "down":
                setDesired(null, name, false);
                return done(0, "", "");
            default:
                return done(2, "", USAGE);
        }
    }

    // ------------------------------------------------------------------ processes

    private static Process done(int exit, String out, String err) {
        return new FakeProcess(exit, out, err.isEmpty() || err.endsWith("\n") ? err : err + "\n");
    }

    /** A process whose stdin, once the app closes it, goes to [work]; a non-null result is the error. */
    private static Process fromStdin(java.util.function.Function<String, String> work) throws IOException {
        PipedInputStream in = new PipedInputStream(64 * 1024);
        PipedOutputStream stdin = new PipedOutputStream(in);
        CountDownLatch done = new CountDownLatch(1);
        String[] error = {null};
        Thread t = new Thread(() -> {
            try {
                byte[] b = in.readNBytes(MAX_CONFIG + 1);
                error[0] = work.apply(new String(b, StandardCharsets.UTF_8));
            } catch (Throwable e) {
                error[0] = String.valueOf(e.getMessage());
            } finally {
                done.countDown();
            }
        }, "tunnels-stdin");
        t.start();
        return new Process() {
            @Override public OutputStream getOutputStream() { return stdin; }
            @Override public InputStream getInputStream() { return new ByteArrayInputStream(new byte[0]); }
            @Override public InputStream getErrorStream() {
                try { done.await(); } catch (InterruptedException ignored) { }
                return new ByteArrayInputStream((error[0] == null ? "" : "plait-tunnels: " + error[0] + "\n")
                        .getBytes(StandardCharsets.UTF_8));
            }
            @Override public int waitFor() throws InterruptedException { done.await(); return error[0] == null ? 0 : 1; }
            @Override public int exitValue() {
                if (done.getCount() > 0) throw new IllegalThreadStateException();
                return error[0] == null ? 0 : 1;
            }
            @Override public void destroy() { t.interrupt(); }
        };
    }
}
