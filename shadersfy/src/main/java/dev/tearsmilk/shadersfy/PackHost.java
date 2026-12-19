package dev.tearsmilk.shadersfy;

import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public final class PackHost {

    private static final long ENTRY_TIME = 315532800000L;

    private HttpServer server;
    private volatile byte[] data;

    public synchronized void start(String bind, int port) throws IOException {
        stop();
        HttpServer s = HttpServer.create(new InetSocketAddress(bind, port), 16);
        s.createContext("/", ex -> {
            byte[] body = data;
            try (ex) {
                String path = ex.getRequestURI().getPath();
                if (body == null || !path.endsWith(".zip") || !"GET".equals(ex.getRequestMethod())) {
                    ex.sendResponseHeaders(404, -1);
                    return;
                }
                ex.getResponseHeaders().set("Content-Type", "application/zip");
                ex.getResponseHeaders().set("Cache-Control", "no-cache");
                ex.sendResponseHeaders(200, body.length);
                try (OutputStream out = ex.getResponseBody()) {
                    out.write(body);
                }
            }
        });
        s.setExecutor(Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "Shadersfy-PackHost");
            t.setDaemon(true);
            return t;
        }));
        s.start();
        server = s;
    }

    public synchronized void stop() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    public boolean running() {
        return server != null;
    }

    public void set(byte[] next) {
        data = next;
    }

    public static Map<String, byte[]> extras(Path root) throws IOException {
        Map<String, byte[]> out = new TreeMap<>();
        if (!Files.isDirectory(root)) {
            return out;
        }
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile).forEach(files::add);
        }
        for (Path f : files) {
            String rel = root.relativize(f).toString().replace('\\', '/');
            if (rel.startsWith("assets/")) {
                out.put(rel, Files.readAllBytes(f));
            }
        }
        return out;
    }

    public static byte[] merge(byte[] base, Map<String, byte[]> extras) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(base.length + 1024);
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(base));
             ZipOutputStream out = new ZipOutputStream(buf)) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                String name = e.getName();
                if (extras.containsKey(name)) {
                    continue;
                }
                ZipEntry n = new ZipEntry(name);
                n.setTime(ENTRY_TIME);
                out.putNextEntry(n);
                if (!e.isDirectory()) {
                    in.transferTo(out);
                }
                out.closeEntry();
            }
            for (Map.Entry<String, byte[]> x : extras.entrySet()) {
                ZipEntry n = new ZipEntry(x.getKey());
                n.setTime(ENTRY_TIME);
                out.putNextEntry(n);
                out.write(x.getValue());
                out.closeEntry();
            }
        }
        return buf.toByteArray();
    }
}
