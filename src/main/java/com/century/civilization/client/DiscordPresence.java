package com.century.civilization.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import java.io.DataInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.Channels;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Shows "Playing Century Civilization" with the logo in the Discord activity.
 * Talks to the local Discord app over its IPC socket (Unix socket on Linux/macOS, named pipe on Windows).
 * No library needed. Never throws: if Discord is closed it retries quietly every 30 seconds.
 * Trap: the status only works when Discord runs on the same computer as the game.
 */
public final class DiscordPresence {
    // ADAPT: application id from discord.com/developers and the Rich Presence art asset key
    private static final String APP_ID = "1581568361060499569";
    private static final String LOGO_KEY = "century_logo";
    private static final String LOGO_TEXT = "Century Civilization";
    // ADAPT: the two text lines, the button label and the button link
    private static final String DETAILS_TEXT = "Private SMP";
    private static final String STATE_TEXT = "In the main menu";
    // ADAPT: the shown maximum of the "x of N" player count
    private static final int MAX_PLAYERS = 10;
    private static final String BUTTON_LABEL = "Century Website";
    private static final String BUTTON_URL = "https://century.success0.com.np/";

    private static final int OP_HANDSHAKE = 0;
    private static final int OP_FRAME = 1;
    private static final int OP_CLOSE = 2;
    private static final int OP_PING = 3;
    private static final int OP_PONG = 4;

    private static boolean started = false;
    private static volatile boolean enabled = true;
    private static volatile Runnable currentCloser = null;
    private static Thread worker = null;
    // ADAPT: where the player's choice is stored (relative to the game folder)
    private static final Path SETTING_FILE = Path.of("config", "century-discord.txt");

    private DiscordPresence() {
    }

    public static synchronized void start() {
        if (started) return;
        started = true;
        enabled = loadSetting();
        long startSeconds = System.currentTimeMillis() / 1000L;
        worker = new Thread(() -> loop(startSeconds), "century-discord-presence");
        worker.setDaemon(true);
        worker.start();
    }

    public static boolean isEnabled() {
        return enabled;
    }

    /** Applies at once: off closes the connection (Discord clears the status), on reconnects within moments. */
    public static void setEnabled(boolean value) {
        if (enabled == value) return;
        enabled = value;
        saveSetting(value);
        if (!value) {
            Runnable closer = currentCloser;
            if (closer != null) closer.run();
        } else if (worker != null) {
            worker.interrupt(); // wakes the retry sleep
        }
    }

    private static boolean loadSetting() {
        try {
            if (Files.exists(SETTING_FILE)) {
                return !Files.readString(SETTING_FILE, StandardCharsets.UTF_8).trim().equalsIgnoreCase("false");
            }
        } catch (Throwable ignored) {
        }
        return true; // default: show the status
    }

    private static void saveSetting(boolean value) {
        try {
            Files.createDirectories(SETTING_FILE.getParent());
            Files.writeString(SETTING_FILE, Boolean.toString(value), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
        }
    }

    private static void loop(long startSeconds) {
        while (true) {
            try {
                if (enabled) session(startSeconds);
            } catch (Throwable ignored) {
                // Discord not running, connection lost or switched off: retry later
            }
            try {
                Thread.sleep(enabled ? 30_000L : 2_000L);
            } catch (InterruptedException e) {
                // woken by the toggle: loop again at once
            }
        }
    }

    private static void session(long startSeconds) throws Exception {
        InputStream rawIn;
        OutputStream out;
        Runnable closer;

        if (System.getProperty("os.name", "").toLowerCase().contains("win")) {
            RandomAccessFile pipe = null;
            for (int i = 0; i < 10 && pipe == null; i++) {
                try {
                    pipe = new RandomAccessFile("\\\\?\\pipe\\discord-ipc-" + i, "rw");
                } catch (Exception ignored) {
                }
            }
            if (pipe == null) return;
            final RandomAccessFile p = pipe;
            rawIn = new InputStream() {
                @Override public int read() throws java.io.IOException { return p.read(); }
                @Override public int read(byte[] b, int off, int len) throws java.io.IOException { return p.read(b, off, len); }
            };
            out = new OutputStream() {
                @Override public void write(int b) throws java.io.IOException { p.write(b); }
                @Override public void write(byte[] b, int off, int len) throws java.io.IOException { p.write(b, off, len); }
            };
            closer = () -> { try { p.close(); } catch (Exception ignored) { } };
        } else {
            SocketChannel channel = null;
            for (Path candidate : unixSocketCandidates()) {
                if (!Files.exists(candidate)) continue;
                try {
                    channel = SocketChannel.open(UnixDomainSocketAddress.of(candidate));
                    break;
                } catch (Exception ignored) {
                }
            }
            if (channel == null) return;
            final SocketChannel c = channel;
            rawIn = Channels.newInputStream(c);
            out = Channels.newOutputStream(c);
            closer = () -> { try { c.close(); } catch (Exception ignored) { } };
        }

        currentCloser = closer;
        final AtomicBoolean alive = new AtomicBoolean(true);
        try (DataInputStream in = new DataInputStream(rawIn)) {
            if (!enabled) return;
            JsonObject hello = new JsonObject();
            hello.addProperty("v", 1);
            hello.addProperty("client_id", APP_ID);
            send(out, OP_HANDSHAKE, hello.toString());
            readFrame(in); // READY

            // Sends the status now, then again only when it changed (Discord limits update speed).
            final OutputStream fout = out;
            Thread updater = new Thread(() -> {
                String last = null;
                while (alive.get()) {
                    try {
                        JsonObject cmd = activityCommand(startSeconds);
                        String snapshot = cmd.getAsJsonObject("args").getAsJsonObject("activity").toString();
                        if (!snapshot.equals(last)) {
                            send(fout, OP_FRAME, cmd.toString());
                            last = snapshot;
                        }
                        Thread.sleep(15_000L);
                    } catch (Throwable t) {
                        return;
                    }
                }
            }, "century-discord-updater");
            updater.setDaemon(true);
            updater.start();

            // Keep reading so Discord's replies and pings never block it.
            while (true) {
                int[] op = new int[1];
                String payload = readFrame(in, op);
                if (op[0] == OP_FRAME) {
                    CenturyModClient.LOGGER.info("[Discord] reply: " + payload);
                }
                if (op[0] == OP_PING) {
                    send(out, OP_PONG, payload);
                } else if (op[0] == OP_CLOSE) {
                    return;
                }
            }
        } finally {
            alive.set(false);
            closer.run();
        }
    }

    private static JsonObject activityCommand(long startSeconds) {
        JsonObject timestamps = new JsonObject();
        timestamps.addProperty("start", startSeconds);

        JsonObject assets = new JsonObject();
        assets.addProperty("large_image", LOGO_KEY);
        assets.addProperty("large_text", LOGO_TEXT);

        JsonObject activity = new JsonObject();
        activity.add("timestamps", timestamps);
        activity.add("assets", assets);
        activity.addProperty("details", DETAILS_TEXT);
        activity.addProperty("state", STATE_TEXT);

        JsonObject button = new JsonObject();
        button.addProperty("label", BUTTON_LABEL);
        button.addProperty("url", BUTTON_URL);
        JsonArray buttons = new JsonArray();
        buttons.add(button);
        activity.add("buttons", buttons);

        // Players online: only on a server. Discord draws the party size as "(1 of 10)" after the state text.
        try {
            Minecraft mc = Minecraft.getInstance();
            ClientPacketListener conn = mc.getConnection();
            if (conn != null && mc.level != null && !mc.isLocalServer()) {
                int online = conn.getOnlinePlayers().size();
                if (online > 0) {
                    int max = Math.max(MAX_PLAYERS, online);
                    JsonArray size = new JsonArray();
                    size.add(online);
                    size.add(max);
                    JsonObject party = new JsonObject();
                    party.addProperty("id", "century-smp");
                    party.add("size", size);
                    activity.add("party", party);
                    activity.addProperty("state", "Players online");
                }
            }
        } catch (Throwable ignored) {
            // no player count this round
        }

        JsonObject args = new JsonObject();
        args.addProperty("pid", ProcessHandle.current().pid());
        args.add("activity", activity);

        JsonObject cmd = new JsonObject();
        cmd.addProperty("cmd", "SET_ACTIVITY");
        cmd.add("args", args);
        cmd.addProperty("nonce", java.util.UUID.randomUUID().toString());
        return cmd;
    }

    private static List<Path> unixSocketCandidates() {
        List<String> bases = new ArrayList<>();
        for (String env : new String[] {"XDG_RUNTIME_DIR", "TMPDIR", "TMP", "TEMP"}) {
            String v = System.getenv(env);
            if (v != null && !v.isEmpty()) bases.add(v);
        }
        bases.add("/tmp");

        // Plain install, Flatpak and Snap keep the socket in different folders.
        String[] subdirs = {"", "app/com.discordapp.Discord", "snap.discord", "app/com.discordapp.DiscordCanary"};
        List<Path> result = new ArrayList<>();
        for (String base : bases) {
            for (String sub : subdirs) {
                for (int i = 0; i < 10; i++) {
                    Path dir = sub.isEmpty() ? Path.of(base) : Path.of(base, sub);
                    result.add(dir.resolve("discord-ipc-" + i));
                }
            }
        }
        return result;
    }

    private static void send(OutputStream out, int op, String json) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        ByteBuffer buf = ByteBuffer.allocate(8 + body.length).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(op).putInt(body.length).put(body);
        synchronized (out) { // the updater thread and the pong reply share this stream
            out.write(buf.array());
            out.flush();
        }
    }

    private static String readFrame(DataInputStream in) throws Exception {
        return readFrame(in, new int[1]);
    }

    private static String readFrame(DataInputStream in, int[] opOut) throws Exception {
        byte[] header = new byte[8];
        in.readFully(header);
        ByteBuffer h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        opOut[0] = h.getInt();
        int length = h.getInt();
        if (length < 0 || length > 1_000_000) throw new java.io.IOException("bad frame length");
        byte[] body = new byte[length];
        in.readFully(body);
        return new String(body, StandardCharsets.UTF_8);
    }
}
