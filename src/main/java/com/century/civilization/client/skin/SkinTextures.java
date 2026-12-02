package com.century.civilization.client.skin;

import com.century.civilization.client.CenturyModClient;
import com.mojang.blaze3d.platform.NativeImage;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/**
 * Downloads player skins from the Century web server (/skins/<name>.png) and registers them
 * as textures. Network work is async, texture registration runs on the render thread.
 * Never throws: until a skin arrives, texture() returns null and callers use the vanilla skin.
 */
public final class SkinTextures {
    /** A player the server has no skin for is asked about again only after this long. */
    private static final long MISS_RETRY_MS = 300_000L;

        /** Known skins are re-checked (cheap ETag request) after this long, so other players' uploads show up. */
    private static final long RECHECK_MS = 120_000L;

    private static final SkinRegistry REGISTRY = new SkinRegistry();
    private static final SkinRegistry CAPES = new SkinRegistry();
    private static final Map<String, Boolean> IN_FLIGHT = new ConcurrentHashMap<>();
    private static final Map<String, Long> LAZY_ASKED = new ConcurrentHashMap<>();
    private static final Map<String, String> ETAGS = new ConcurrentHashMap<>();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private SkinTextures() {}

    /** Texture id of a player's downloaded cape, or null. */
    public static Identifier cape(String name) {
        SkinRegistry.Entry e = CAPES.get(name);
        return e == null ? null : Identifier.fromNamespaceAndPath("century", e.path());
    }

    /** Forces a cape re-download, for example right after the local player uploads a cape. */
    public static void refreshCape(String name) {
        String key = SkinRegistry.key(name);
        if (key == null) return;
        LAZY_ASKED.remove("cape:" + key);
        ETAGS.remove("cape:" + key);
        fetch(key, true, true);
    }

    /** Texture id of a player's downloaded skin, or null. */
    public static Identifier texture(String name) {
        SkinRegistry.Entry e = REGISTRY.get(name);
        return e == null ? null : Identifier.fromNamespaceAndPath("century", e.path());
    }

    public static boolean isSlim(String name) {
        SkinRegistry.Entry e = REGISTRY.get(name);
        return e != null && e.slim();
    }

    /** Called when a player is rendered. Cheap: known skins return at once, misses retry every 5 minutes. */
        public static void requestLazy(String name) {
        String key = SkinRegistry.key(name);
        if (key == null) return;
        long now = System.currentTimeMillis();
        long wait = REGISTRY.has(key) ? RECHECK_MS : MISS_RETRY_MS;
        Long last = LAZY_ASKED.get(key);
        if (last == null || now - last >= wait) {
            LAZY_ASKED.put(key, now);
            fetch(key, false, false);
        }
        long waitCape = CAPES.has(key) ? RECHECK_MS : MISS_RETRY_MS;
        Long lastCape = LAZY_ASKED.get("cape:" + key);
        if (lastCape == null || now - lastCape >= waitCape) {
            LAZY_ASKED.put("cape:" + key, now);
            fetch(key, false, true);
        }
    }

    /** Forces a re-download, for example right after the local player uploads a new skin. */
    public static void refresh(String name) {
        String key = SkinRegistry.key(name);
        if (key == null) return;
        LAZY_ASKED.remove(key);
        ETAGS.remove(key);
        fetch(key, true, false);
    }

    private static void fetch(String key, boolean bustCache, boolean isCape) {
        final String id = (isCape ? "cape:" : "") + key;
        if (IN_FLIGHT.putIfAbsent(id, Boolean.TRUE) != null) return;
        CompletableFuture.runAsync(() -> {
            try {
                String url = CenturyModClient.API_BASE_URL + (isCape ? "/capes/" : "/skins/") + key + ".png"
                        + (bustCache ? "?v=" + System.currentTimeMillis() : "");
                HttpRequest.Builder rb = HttpRequest.newBuilder()
                        .uri(URI.create(url))
                        .timeout(Duration.ofSeconds(15))
                        .header("User-Agent", "CenturyMod-Client")
                        .GET();
                String etag = ETAGS.get(id);
                if (etag != null && !bustCache) rb.header("If-None-Match", etag);
                HttpResponse<byte[]> resp = HTTP.send(rb.build(), HttpResponse.BodyHandlers.ofByteArray());
                if (resp.statusCode() == 304) return; // unchanged
                String type = resp.headers().firstValue("Content-Type").orElse("").toLowerCase();
                // The web server falls back to an HTML page for unknown paths, so check the type.
                if (resp.statusCode() != 200 || !type.contains("image/png")) return;
                byte[] bytes = resp.body();
                if ((isCape ? SkinFileCheck.checkCape(bytes) : SkinFileCheck.check(bytes)) != null) return;
                resp.headers().firstValue("ETag").ifPresent(t -> ETAGS.put(id, t));
                NativeImage img = NativeImage.read(new java.io.ByteArrayInputStream(bytes));
                boolean slim = !isCape && SkinModel.isSlim(img.getPixelsABGR(), img.getWidth(), img.getHeight());
                Minecraft.getInstance().execute(() -> register(key, img, slim, isCape));
            } catch (Throwable ignored) {
                // fail soft: the vanilla skin stays
            } finally {
                IN_FLIGHT.remove(id);
            }
        });
    }

    private static void register(String key, NativeImage img, boolean slim, boolean isCape) {
        try {
            Minecraft mc = Minecraft.getInstance();
            SkinRegistry reg = isCape ? CAPES : REGISTRY;
            String path = reg.nextPath(isCape ? "capes" : "skins", key);
            if (path == null) return;
            Identifier id = Identifier.fromNamespaceAndPath("century", path);
            mc.getTextureManager().register(id, new DynamicTexture(() -> "century " + (isCape ? "cape " : "skin ") + key, img));
            SkinRegistry.Entry old = reg.put(key, path, slim);
            if (old != null && !old.path().equals(path)) {
                mc.getTextureManager().release(Identifier.fromNamespaceAndPath("century", old.path()));
            }
        } catch (Throwable ignored) {
        }
    }
}
