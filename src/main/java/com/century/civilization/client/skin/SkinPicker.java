package com.century.civilization.client.skin;

import com.century.civilization.client.CenturyModClient;
import java.net.http.HttpClient;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.lwjgl.sdl.SDLDialog;
import org.lwjgl.sdl.SDL_DialogFileCallback;
import org.lwjgl.sdl.SDL_DialogFileFilter;
import org.lwjgl.system.MemoryUtil;

/**
 * Click-the-avatar flow: opens the native SDL file dialog (already shipped with Minecraft 26.3),
 * validates the PNG, uploads it to the Century web server and refreshes the local texture.
 * Cancel does nothing. Reading and uploading run off the render thread; progress is exposed
 * through status() for the profile card.
 */
public final class SkinPicker {
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private static volatile boolean busy = false;
    private static volatile String status = "";
    private static volatile int statusColor = 0xFFAAAAAA;
    private static volatile long statusUntil = 0L;
    /** Kept alive until the next dialog, because SDL may still touch it right after the callback returns. */
    private static SDL_DialogFileCallback lastCallback;
    private static volatile long dialogOpenedAt = 0L;
    private static volatile boolean callbackRan = false;

    private SkinPicker() {}

    /** True while an upload or a live dialog is in progress. A dialog that never answered counts as not busy, so the avatar stays clickable. */
    public static boolean isBusy() {
        return busy && !dialogStuck();
    }

    /** The dialog was opened more than 3 seconds ago and has not called back: no dialog backend, or it is hidden. */
    private static boolean dialogStuck() {
        return busy && !callbackRan && dialogOpenedAt > 0L
                && System.currentTimeMillis() - dialogOpenedAt > 3000L;
    }

    /** Fallback for systems without a working file dialog: offer the website, where upload works everywhere. */
    private static void openWebsiteFallback() {
        try {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            net.minecraft.client.gui.screens.ConfirmLinkScreen.confirmLinkNow(
                    mc.gui.screen(), java.net.URI.create(CenturyModClient.API_BASE_URL));
        } catch (Throwable t) {
            CenturyModClient.LOGGER.error("[SkinPicker] Could not open the website fallback", t);
            set("Upload on the website: " + CenturyModClient.API_BASE_URL, 0xFFFFAA00, 10000);
        }
    }

    /** Current status line, or "" when none (messages fade after a few seconds). */
    public static String status() {
        return !busy && System.currentTimeMillis() > statusUntil ? "" : status;
    }

    public static int statusColor() {
        return statusColor;
    }

    private static void set(String text, int color, long ttlMs) {
        status = text;
        statusColor = color;
        statusUntil = System.currentTimeMillis() + ttlMs;
    }

    /** Opens the file dialog and uploads the chosen skin. Call from the render (main) thread. */
    public static void pickAndUpload() {
        if (busy) {
            if (dialogStuck()) {
                CenturyModClient.LOGGER.warn("[SkinPicker] File dialog never answered, offering the website instead");
                busy = false;
                openWebsiteFallback();
            }
            return;
        }
        if (!CenturyModClient.isLoggedIn()) {
            set("Log in to Century to upload a skin.", 0xFFFF5555, 4000);
            return;
        }
        String name = CenturyModClient.getAuthenticatedUsername();
        String token = CenturyModClient.getAuthToken();
        if (name == null || name.isBlank() || token == null || token.isBlank()) {
            set("Log in to Century to upload a skin.", 0xFFFF5555, 4000);
            return;
        }
        busy = true;
        CenturyModClient.LOGGER.info("[SkinPicker] Opening SDL file dialog");
        ByteBuffer filterName = null;
        ByteBuffer filterPattern = null;
        SDL_DialogFileFilter.Buffer filters = null;
        try {
            // Only free the old callback once it has fired; a pending one may still be called by SDL.
            if (lastCallback != null && callbackRan) {
                lastCallback.free();
            }
            lastCallback = null;
            final ByteBuffer fn = MemoryUtil.memUTF8("PNG images");
            final ByteBuffer fp = MemoryUtil.memUTF8("png");
            filterName = fn;
            filterPattern = fp;
            filters = SDL_DialogFileFilter.malloc(1);
            filters.name(fn);
            filters.pattern(fp);
            final SDL_DialogFileFilter.Buffer fb = filters;

            callbackRan = false;
            lastCallback = SDL_DialogFileCallback.create((userdata, fileList, filter) -> {
                callbackRan = true;
                CenturyModClient.LOGGER.info("[SkinPicker] SDL dialog callback fired, fileList=" + fileList);
                set("", 0xFFAAAAAA, 0L); // drop the "no window" hint once the dialog answered
                String picked = null;
                boolean failed = fileList == 0L;
                if (!failed) {
                    long first = MemoryUtil.memGetAddress(fileList);
                    if (first != 0L) picked = MemoryUtil.memUTF8(first);
                }
                MemoryUtil.memFree(fn);
                MemoryUtil.memFree(fp);
                fb.free();
                if (failed) {
                    set("Could not open the file dialog.", 0xFFFF5555, 6000);
                    busy = false;
                    return;
                }
                if (picked == null || picked.isEmpty()) { // cancelled: do nothing
                    busy = false;
                    return;
                }
                final String path = picked;
                Thread t = new Thread(() -> {
                    try {
                        upload(name, token, Path.of(path));
                    } finally {
                        busy = false;
                    }
                }, "century-skin-upload");
                t.setDaemon(true);
                t.start();
            });

            String home = System.getProperty("user.home", "");
            String start = home.isEmpty() ? null : home + java.io.File.separator;
            final long openedAt = System.currentTimeMillis();
            dialogOpenedAt = openedAt;
            long window = 0L;
            try {
                window = net.minecraft.client.Minecraft.getInstance().getWindow().handle();
            } catch (Throwable ignored) {
                // no parent window: the dialog can still open
            }
            CenturyModClient.LOGGER.info("[SkinPicker] Calling SDL_ShowOpenFileDialog, window=" + window);
            SDLDialog.SDL_ShowOpenFileDialog(lastCallback, 0L, window, filters, start, false);
            // Some systems have no dialog backend: SDL then returns without ever calling back.
            Thread guard = new Thread(() -> {
                try {
                    Thread.sleep(3000L);
                } catch (InterruptedException ignored) {
                    return;
                }
                if (busy && dialogOpenedAt == openedAt && !callbackRan) {
                    set("No file window? Click your avatar again to upload on the website.", 0xFFFFAA00, 8000);
                }
            }, "century-skin-dialog-guard");
            guard.setDaemon(true);
            guard.start();
        } catch (Throwable ex) {
            CenturyModClient.LOGGER.error("[SkinPicker] SDL dialog call failed", ex);
            if (filterName != null) MemoryUtil.memFree(filterName);
            if (filterPattern != null) MemoryUtil.memFree(filterPattern);
            if (filters != null) filters.free();
            set("Could not open the file dialog.", 0xFFFF5555, 6000);
            busy = false;
        }
    }

    private static void upload(String name, String token, Path file) {
        byte[] data;
        try {
            if (Files.size(file) > SkinFileCheck.MAX_BYTES) {
                set("File too big (max " + (SkinFileCheck.MAX_BYTES / 1024) + " KB).", 0xFFFF5555, 6000);
                return;
            }
            data = Files.readAllBytes(file);
        } catch (Exception ex) {
            set("Could not read that file.", 0xFFFF5555, 6000);
            return;
        }
                boolean cape = SkinFileCheck.looksLikeCape(data);
        String problem = cape ? SkinFileCheck.checkCape(data) : SkinFileCheck.check(data);
        if (problem != null) {
            set(problem, 0xFFFF5555, 6000);
            return;
        }
        String label = cape ? "cape" : "skin";
        set("Uploading " + label + "...", 0xFFAAAAAA, 30000);
        String fileName = file.getFileName() != null ? file.getFileName().toString() : label + ".png";
        SkinUploader.Result r = cape
                ? SkinUploader.uploadCape(HTTP, CenturyModClient.API_BASE_URL, token, fileName, data)
                : SkinUploader.upload(HTTP, CenturyModClient.API_BASE_URL, token, fileName, data);
        if (r.ok()) {
            if (cape) SkinTextures.refreshCape(name);
            else SkinTextures.refresh(name);
            set(cape ? "Cape uploaded!" : "Skin uploaded!", 0xFF55FF55, 5000);
        } else {
            set(r.message(), 0xFFFF5555, 6000);
        }
    }
}
