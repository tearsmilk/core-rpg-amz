package dev.tearsmilk.shadersfy;

import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public final class PackService {

    public record Pack(String url, String hash, long size, long checkedAt) {
    }

    private static final UUID PACK_ID = UUID.nameUUIDFromBytes("shadersfy".getBytes(StandardCharsets.UTF_8));
    private static final long MAX_SIZE = 250L * 1024 * 1024;

    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(15))
            .build();
    private volatile Pack pack;

    public Pack pack() {
        return pack;
    }

    public static String sourceUrl(String url, String repo, String branch, String path) {
        if (url != null && !url.isBlank()) {
            return url.trim();
        }
        String p = path.startsWith("/") ? path.substring(1) : path;
        return "https://raw.githubusercontent.com/" + repo + "/" + branch + "/" + p;
    }

    public CompletableFuture<Pack> fetch(String url) {
        return download(url).thenApply(body -> of(url, body));
    }

    public static Pack of(String url, byte[] body) {
        return new Pack(url, sha1(body), body.length, System.currentTimeMillis());
    }

    public CompletableFuture<byte[]> download(String url) {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(60))
                .header("User-Agent", "Shadersfy")
                .header("Cache-Control", "no-cache")
                .GET()
                .build();
        return http.sendAsync(req, HttpResponse.BodyHandlers.ofByteArray()).thenApply(r -> {
            if (r.statusCode() != 200) {
                throw new IllegalStateException("HTTP " + r.statusCode());
            }
            byte[] body = r.body();
            if (body.length == 0 || body.length > MAX_SIZE) {
                throw new IllegalStateException("размер " + body.length);
            }
            if (body.length < 4 || body[0] != 'P' || body[1] != 'K') {
                throw new IllegalStateException("это не zip");
            }
            return body;
        });
    }

    public boolean set(Pack next) {
        Pack prev = pack;
        pack = next;
        return prev == null || !prev.hash().equals(next.hash());
    }

    public void send(Player p, boolean required, Component prompt) {
        Pack cur = pack;
        if (cur == null) {
            return;
        }
        String url = cur.url() + (cur.url().contains("?") ? "&" : "?") + "v=" + cur.hash().substring(0, 12);
        ResourcePackInfo info = ResourcePackInfo.resourcePackInfo(PACK_ID, URI.create(url), cur.hash());
        p.sendResourcePacks(ResourcePackRequest.resourcePackRequest()
                .packs(info)
                .required(required)
                .replace(true)
                .prompt(prompt)
                .build());
    }

    public static UUID id() {
        return PACK_ID;
    }

    public static String sha1(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String size(long bytes) {
        if (bytes < 1024) {
            return bytes + " Б";
        }
        if (bytes < 1024 * 1024) {
            return String.format(java.util.Locale.ROOT, "%.1f КБ", bytes / 1024.0);
        }
        return String.format(java.util.Locale.ROOT, "%.1f МБ", bytes / 1024.0 / 1024.0);
    }

    static IOException unwrap(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null && c != c.getCause()) {
            c = c.getCause();
        }
        return c instanceof IOException io ? io : new IOException(c.getMessage() == null ? c.getClass().getSimpleName() : c.getMessage(), c);
    }
}
