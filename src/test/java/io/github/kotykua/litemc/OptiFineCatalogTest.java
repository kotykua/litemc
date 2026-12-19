package io.github.kotykua.litemc;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class OptiFineCatalogTest {
    private static final String RELEASE = """
            {"mcversion":"1.20.1","type":"HD_U","patch":"I6","filename":"OptiFine_1.20.1_HD_U_I6.jar",
             "forge":"Forge 47.2.18","_id":"internal","__v":0}
            """;
    private static final String PREVIEW = """
            {"mcversion":"1.20.1","type":"HD_U_I6","patch":"pre1","filename":"preview_OptiFine_1.20.1_HD_U_I6_pre1.jar"}
            """;
    private static final OptiFineVersion PREVIEW_BUILD = new OptiFineVersion("1.20.1", "HD_U_I6", "pre1", null, null);

    @TempDir
    Path cache;

    private HttpServer server;
    private OptiFineCatalog catalog;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        URI api = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/optifine/");
        var store = new ArtifactStore(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build());
        catalog = new OptiFineCatalog(cache, store, api);
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void readsCompleteAndVersionSpecificCatalogs() throws Exception {
        route("/optifine/versionList", "[" + RELEASE + "," + PREVIEW + "]");
        route("/optifine/1.20.1", "[" + PREVIEW + "]");
        route("/optifine/0.0.0", "[]");

        var builds = catalog.versions();
        assertEquals(2, builds.size());
        assertEquals(new OptiFineVersion("1.20.1", "HD_U", "I6", "OptiFine_1.20.1_HD_U_I6.jar", "Forge 47.2.18"),
                builds.get(0));
        assertFalse(builds.get(0).isPreview());
        assertTrue(builds.get(1).isPreview());
        assertEquals(builds.subList(1, 2), catalog.versions("1.20.1"));
        assertTrue(catalog.versions("0.0.0").isEmpty());
    }

    @Test
    void followsRedirectsAndRepairsDamagedCachedInstaller() throws Exception {
        byte[] jar = installerJar();
        var downloads = new AtomicInteger();
        redirect("/optifine/1.20.1/HD_U_I6/pre1", "/maven/optifine.jar");
        redirect("/maven/optifine.jar", "/mirror/optifine.jar");
        server.createContext("/mirror/optifine.jar", exchange -> {
            try (exchange) {
                downloads.incrementAndGet();
                exchange.getResponseHeaders().set("X-BMCLAPI-Hash", sha1(jar));
                exchange.sendResponseHeaders(200, jar.length);
                exchange.getResponseBody().write(jar);
            }
        });

        Path installer = catalog.installer(PREVIEW_BUILD);
        assertArrayEquals(jar, Files.readAllBytes(installer));
        assertEquals(installer, catalog.installer(PREVIEW_BUILD));
        assertEquals(1, downloads.get());

        byte[] damaged = jar.clone();
        damaged[0] ^= 1;
        Files.write(installer, damaged);
        assertEquals(installer, catalog.installer(PREVIEW_BUILD));
        assertArrayEquals(jar, Files.readAllBytes(installer));
        assertEquals(2, downloads.get());
    }

    @Test
    void rejectsCatalogEntriesWithMissingFieldsOrInvalidVersions() throws Exception {
        route("/optifine/0.1", "[{}]");
        route("/optifine/0.2", "[{\"mcversion\":\"../bad\",\"type\":\"HD_U\",\"patch\":\"I6\"}]");
        assertThrows(IOException.class, () -> catalog.versions("0.1"));
        assertThrows(IOException.class, () -> catalog.versions("0.2"));
        assertThrows(IllegalArgumentException.class, () -> catalog.versions("../bad"));
    }

    @Test
    void rejectsNullCatalogEntries() throws Exception {
        route("/optifine/0.3", "[null]");
        IOException failure = assertThrows(IOException.class, () -> catalog.versions("0.3"));
        assertTrue(failure.getMessage().contains("empty OptiFine entry"));
    }

    @Test
    void rejectsStructurallyInvalidJarEvenWhenChecksumMatches() throws Exception {
        byte[] jar = emptyJar();
        server.createContext("/optifine/1.20.1/HD_U_I6/pre1", exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("X-BMCLAPI-Hash", sha1(jar));
                exchange.sendResponseHeaders(200, jar.length);
                exchange.getResponseBody().write(jar);
            }
        });
        assertThrows(IOException.class, () -> catalog.installer(PREVIEW_BUILD));
    }

    @Test
    void rejectsInstallerWhenMirrorOmitsChecksum() throws Exception {
        byte[] jar = installerJar();
        routeBytes("/optifine/1.20.1/HD_U_I6/pre1", jar);

        assertThrows(IOException.class, () -> catalog.installer(PREVIEW_BUILD));
        try (var entries = Files.walk(cache)) {
            assertTrue(entries.noneMatch(Files::isRegularFile));
        }
    }

    @Test
    void rejectsMismatchedMirrorChecksumsAndInvalidArchives() throws Exception {
        byte[] jar = installerJar();
        server.createContext("/optifine/1.20.1/HD_U_I6/pre1", exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("Location", "/mirror/optifine.jar");
                exchange.getResponseHeaders().set("X-BMCLAPI-Hash", "0".repeat(40));
                exchange.sendResponseHeaders(302, -1);
            }
        });
        server.createContext("/mirror/optifine.jar", exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("X-BMCLAPI-Hash", sha1(jar));
                exchange.sendResponseHeaders(200, jar.length);
                exchange.getResponseBody().write(jar);
            }
        });
        route("/optifine/1.20.1/HD_U_I6/pre2", "<html>Mirror unavailable</html>");

        assertThrows(IOException.class, () -> catalog.installer(PREVIEW_BUILD));
        var otherBuild = new OptiFineVersion("1.20.1", "HD_U_I6", "pre2", null, null);
        assertThrows(IOException.class, () -> catalog.installer(otherBuild));
        try (var entries = Files.walk(cache)) {
            assertTrue(entries.noneMatch(Files::isRegularFile));
        }
    }

    private void route(String path, String text) {
        routeBytes(path, text.getBytes(UTF_8));
    }

    private void routeBytes(String path, byte[] bytes) {
        server.createContext(path, exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
    }

    private void redirect(String source, String destination) {
        server.createContext(source, exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("Location", destination);
                exchange.sendResponseHeaders(302, -1);
            }
        });
    }

    private static byte[] emptyJar() throws IOException {
        var output = new ByteArrayOutputStream();
        try (var jar = new JarOutputStream(output)) {
            jar.putNextEntry(new JarEntry("empty.txt"));
            jar.write(1);
            jar.closeEntry();
        }
        return output.toByteArray();
    }

    private static byte[] installerJar() throws IOException {
        var output = new ByteArrayOutputStream();
        try (var jar = new JarOutputStream(output)) {
            jar.putNextEntry(new JarEntry("optifine/Installer.class"));
            jar.write(1);
            jar.closeEntry();
        }
        return output.toByteArray();
    }

    private static String sha1(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(data));
        } catch (java.security.NoSuchAlgorithmException failure) {
            throw new AssertionError(failure);
        }
    }
}
