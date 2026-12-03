package dev.ikm.tinkar.service.provisioning;

import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * A Maven repository on the loopback address, serving the files a test puts in it and answering
 * 404 for any other: what the dataset resolver reads from Nexus, without Nexus. Records the
 * path and {@code Authorization} header of each request.
 */
final class FakeRepository implements AutoCloseable {

    /** A request the repository answered. */
    record Request(String path, String authorization) {
    }

    private final HttpServer server;
    private final Map<String, byte[]> files = new ConcurrentHashMap<>();
    private final List<Request> requests = new CopyOnWriteArrayList<>();

    FakeRepository() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.add(new Request(path, exchange.getRequestHeaders().getFirst("Authorization")));
            byte[] body = files.get(path);
            if (body == null) {
                exchange.sendResponseHeaders(404, -1);
            } else {
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            }
            exchange.close();
        });
        server.start();
    }

    /** The repository's base URL, ending in {@code /repo/}. */
    String baseUrl() {
        return "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort() + "/repo/";
    }

    /** Serves {@code body} at {@code /repo/<path>}. */
    FakeRepository put(String path, byte[] body) {
        files.put("/repo/" + path, body);
        return this;
    }

    FakeRepository put(String path, String body) {
        return put(path, body.getBytes(StandardCharsets.UTF_8));
    }

    List<Request> requests() {
        return requests;
    }

    /** An artifact's version list, its {@code maven-metadata.xml}. */
    static String versions(String... versions) {
        StringBuilder xml = new StringBuilder("<metadata><versioning><versions>");
        for (String version : versions) {
            xml.append("<version>").append(version).append("</version>");
        }
        return xml.append("</versions></versioning></metadata>").toString();
    }

    /** A snapshot version's {@code maven-metadata.xml}: one entry per classifier, extension and value. */
    static String snapshotVersions(String[]... entries) {
        StringBuilder xml = new StringBuilder("<metadata><versioning><snapshotVersions>");
        for (String[] entry : entries) {
            xml.append("<snapshotVersion>");
            if (!entry[0].isEmpty()) {
                xml.append("<classifier>").append(entry[0]).append("</classifier>");
            }
            xml.append("<extension>").append(entry[1]).append("</extension>")
                    .append("<value>").append(entry[2]).append("</value>")
                    .append("</snapshotVersion>");
        }
        return xml.append("</snapshotVersions></versioning></metadata>").toString();
    }

    /** A zip holding each name with its text: {@code name, text, name, text, ...}. */
    static byte[] zip(String... namesAndTexts) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (int i = 0; i < namesAndTexts.length; i += 2) {
                zip.putNextEntry(new ZipEntry(namesAndTexts[i]));
                zip.write(namesAndTexts[i + 1].getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
