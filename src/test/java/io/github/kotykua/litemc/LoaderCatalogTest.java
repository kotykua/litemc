package io.github.kotykua.litemc;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class LoaderCatalogTest {
    @TempDir
    Path temp;
    private HttpServer server;
    private URI base;
    private ArtifactStore store;
    private LoaderCatalog catalog;

    private static String sha1(byte[] b) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(b));
    }

    private static String md5(byte[] b) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(b));
    }

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        store = new ArtifactStore(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build());
        catalog = catalog(Map.of(Loader.FABRIC, base.resolve("fabric/"), Loader.QUILT, base.resolve("quilt/"),
                Loader.FORGE, base, Loader.NEOFORGE, base, Loader.LITELOADER, base.resolve("lite/")));
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private LoaderCatalog catalog(Map<Loader, URI> endpoints) {
        return new LoaderCatalog(temp.resolve("cache"), store, endpoints);
    }

    private void text(String path, String body) {
        bytes(path, body.getBytes(UTF_8));
    }

    private void bytes(String path, byte[] body) {
        server.createContext(path, e -> {
            try (e) {
                e.sendResponseHeaders(200, body.length);
                e.getResponseBody().write(body);
            }
        });
    }

    private void status(String path, int code) {
        server.createContext(path, e -> {
            try (e) {
                e.sendResponseHeaders(code, -1);
            }
        });
    }

    @Test
    void readsFabricAndQuiltVersionsAndProfiles() throws Exception {
        for (String flavor : new String[]{"fabric", "quilt"}) {
            text("/" + flavor + "/1.20.1", "[{\"loader\":{\"version\":\"0.15." + flavor + "\"}},{\"loader\":{\"version\":\"0.14\"}}]");
            text("/" + flavor + "/1.20.1/0.15." + flavor + "/profile/json", "{\"id\":\"custom\",\"mainClass\":\"example.Main\"}");
            Loader loader = flavor.equals("fabric") ? Loader.FABRIC : Loader.QUILT;
            assertEquals(java.util.List.of("0.15." + flavor, "0.14"), catalog.versions(loader, "1.20.1"));
            assertEquals("custom", catalog.profile(loader, "1.20.1", "0.15." + flavor, temp.resolve(flavor)).id());
        }
    }

    @Test
    void mavenVersionOrderingAndForgeNeoForgeNameRules() throws Exception {
        text("/net/minecraftforge/forge/maven-metadata.xml", "<metadata><versioning><versions><version>1.20.1-47.1</version><version>1.20.1-47.2</version><version>1.19.4-45</version></versions></versioning></metadata>");
        assertEquals(java.util.List.of("47.2", "47.1"), catalog.versions(Loader.FORGE, "1.20.1"));
        text("/net/neoforged/forge/maven-metadata.xml", "<metadata><versioning><versions><version>1.20.1-47.3</version><version>1.20.1-47.2</version></versions></versioning></metadata>");
        assertEquals(java.util.List.of("47.2", "47.3"), catalog.versions(Loader.NEOFORGE, "1.20.1"));
        text("/net/neoforged/neoforge/maven-metadata.xml", "<metadata><versioning><versions><version>20.4.1</version><version>20.4.2</version><version>21.0</version></versions></versioning></metadata>");
        assertEquals(java.util.List.of("20.4.2", "20.4.1"), catalog.versions(Loader.NEOFORGE, "1.20.4"));
        assertTrue(catalog.versions(Loader.NEOFORGE, "bad-version").isEmpty());
    }

    @Test
    void mavenInstallersUseVersionCoordinatesAndTrustedSha1Sidecar() throws Exception {
        byte[] jar = {1, 2, 3, 4};
        text("/net/minecraftforge/forge/1.20.1-47.2/forge-1.20.1-47.2-installer.jar.sha1", sha1(jar) + "  installer.jar\n");
        bytes("/net/minecraftforge/forge/1.20.1-47.2/forge-1.20.1-47.2-installer.jar", jar);
        Path forge = catalog.installer(Loader.FORGE, "1.20.1", "47.2");
        assertArrayEquals(jar, Files.readAllBytes(forge));
        assertTrue(forge.toString().contains("1.20.1-47.2-installer.jar"));
        assertEquals(forge, catalog.installer(Loader.FORGE, "1.20.1", "47.2"));
        text("/net/neoforged/forge/1.20.1-47.2/forge-1.20.1-47.2-installer.jar.sha1", sha1(jar));
        bytes("/net/neoforged/forge/1.20.1-47.2/forge-1.20.1-47.2-installer.jar", jar);
        assertTrue(catalog.installer(Loader.NEOFORGE, "1.20.1", "47.2").toString().contains("forge-1.20.1-47.2-installer.jar"));
    }

    @Test
    void liteCatalogProfilesChecksumAndDependencyNormalization() throws Exception {
        byte[] jar = {5, 6, 7};
        String path = "/lite/com/mumfrey/liteloader/1.12.2/liteloader.jar";
        text("/lite/versions.json", "{\"versions\":{\"1.12.2\":{\"artefacts\":{\"com.mumfrey:liteloader\":{\"latest\":{\"version\":\"1.12.2\",\"file\":\"liteloader.jar\",\"md5\":\"" + md5(jar) + "\",\"stream\":\"RELEASE\",\"tweakClass\":\"com.example.Tweak\",\"libraries\":[{\"name\":\"org.ow2.asm:asm:9.0\",\"url\":\"http://ignored/\"},{\"name\":\"x:y:1\",\"url\":\"http://example.invalid/\"}]}}}}}}");
        bytes(path, jar);
        assertEquals(java.util.List.of("1.12.2"), catalog.versions(Loader.LITELOADER, "1.12.2"));
        Metadata.Client profile = catalog.profile(Loader.LITELOADER, "1.12.2", "1.12.2", temp.resolve("libs"));
        assertEquals("1.12.2-liteloader-1.12.2", profile.id());
        assertEquals("com.example.Tweak", profile.arguments().game().get(1).getAsString());
        assertEquals("https://repo.maven.apache.org/maven2/", profile.libraries().get(0).url());
        assertEquals("https://example.invalid/", profile.libraries().get(1).url());
        assertEquals(3, profile.libraries().size());
    }

    @Test
    void liteSnapshotsAndInvalidVersionsAndChecksumAreRejected() throws Exception {
        byte[] jar = {9};
        text("/lite/versions.json", "{\"versions\":{\"1.12.2\":{\"snapshots\":{\"com.mumfrey:liteloader\":{\"latest\":{\"version\":\"SNAP\",\"file\":\"snap.jar\",\"md5\":\"" + md5(jar) + "\",\"stream\":\"SNAPSHOT\",\"tweakClass\":\"T\",\"libraries\":[]}}}}}}");
        bytes("/lite/com/mumfrey/liteloader/SNAP/snap.jar", jar);
        assertEquals(java.util.List.of("SNAP"), catalog.versions(Loader.LITELOADER, "1.12.2"));
        assertEquals("T", catalog.profile(Loader.LITELOADER, "1.12.2", "SNAP", temp.resolve("libs")).arguments().game().get(1).getAsString());
        assertThrows(IllegalArgumentException.class, () -> catalog.profile(Loader.LITELOADER, "1.12.2", "missing", temp.resolve("libs")));
        assertThrows(IllegalArgumentException.class, () -> catalog.versions(Loader.FABRIC, "../bad"));
    }

    @Test
    void liteRedirectRejectsUntrustedHost() throws Exception {
        text("/lite/versions.json", "{\"versions\":{\"1.12.2\":{\"artefacts\":{\"com.mumfrey:liteloader\":{\"latest\":{\"version\":\"V\",\"file\":\"x.jar\",\"md5\":\"" + "0".repeat(32) + "\",\"stream\":\"RELEASE\",\"tweakClass\":\"T\",\"libraries\":[]}}}}}}");
        server.createContext("/lite/com/mumfrey/liteloader/1.12.2/x.jar", e -> {
            try (e) {
                e.getResponseHeaders().set("Location", "https://evil.example/x.jar");
                e.sendResponseHeaders(302, -1);
            }
        });
        assertThrows(IOException.class, () -> catalog.profile(Loader.LITELOADER, "1.12.2", "V", temp.resolve("libs")));
    }

    @Test
    void cacheFallbackAndMalformedMetadataAreHandled() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        server.createContext("/fabric/1.20.1", e -> {
            try (e) {
                hits.incrementAndGet();
                e.sendResponseHeaders(200, 2);
                e.getResponseBody().write("[]".getBytes(UTF_8));
            }
        });
        assertTrue(catalog.versions(Loader.FABRIC, "1.20.1").isEmpty());
        assertEquals(1, hits.get());
        text("/quilt/1.20.2", "not-json");
        assertThrows(IOException.class, () -> catalog.versions(Loader.QUILT, "1.20.2"));
        text("/quilt/1.20.3", "<html>bad</html>");
        assertThrows(IOException.class, () -> catalog.versions(Loader.QUILT, "1.20.3"));
        server.stop(0);
        assertTrue(catalog.versions(Loader.FABRIC, "1.20.1").isEmpty());
    }

    @Test
    void corruptedCacheIsReplacedFromNetwork() throws Exception {
        text("/fabric/1.20.1/0.15.x/profile/json", "{\"id\":\"custom\",\"mainClass\":\"example.Main\"}");
        Path cache = temp.resolve("cache/metadata/FABRIC/1.20.1/0.15.x.json");
        Files.createDirectories(cache.getParent());
        Files.writeString(cache, "{ not valid json");
        assertEquals("custom", catalog.profile(Loader.FABRIC, "1.20.1", "0.15.x", temp.resolve("libs")).id());
        assertEquals("{\"id\":\"custom\",\"mainClass\":\"example.Main\"}", Files.readString(cache));
    }

    @Test
    void corruptedCacheWithUnavailableNetworkFails() throws Exception {
        Path cache = temp.resolve("cache/metadata/FABRIC/1.20.1/0.15.x.json");
        Files.createDirectories(cache.getParent());
        Files.writeString(cache, "{ not valid json");
        server.stop(0);
        assertThrows(IOException.class, () -> catalog.profile(Loader.FABRIC, "1.20.1", "0.15.x", temp.resolve("libs")));
        assertFalse(Files.isRegularFile(cache));
    }

    @Test
    void defaultConstructorAndNeoForgeVersionPrefixEdges() throws Exception {
        assertDoesNotThrow(() -> new LoaderCatalog(temp.resolve("default-cache"), store));
        text("/net/neoforged/neoforge/maven-metadata.xml", "<metadata><versioning><versions><version>21.0.1</version><version>21.0.2</version><version>21.1</version><version>20.4.0.1</version></versions></versioning></metadata>");
        assertEquals(java.util.List.of("21.0.2", "21.0.1"), catalog.versions(Loader.NEOFORGE, "1.21"));
        assertEquals(java.util.List.of("20.4.0.1"), catalog.versions(Loader.NEOFORGE, "20.4"));
    }

    @Test
    void liteInvalidChecksumIsRejected() throws Exception {
        text("/lite/versions.json", "{\"versions\":{\"1.12.2\":{\"artefacts\":{\"com.mumfrey:liteloader\":{\"latest\":{\"version\":\"V\",\"file\":\"x.jar\",\"md5\":\"not-md5\",\"stream\":\"RELEASE\",\"tweakClass\":\"T\",\"libraries\":[]}}}}}}");
        IOException failure = assertThrows(IOException.class,
                () -> catalog.profile(Loader.LITELOADER, "1.12.2", "V", temp.resolve("libs")));
        assertTrue(failure.getMessage().contains("Invalid LiteLoader checksum"));
    }

    @Test
    void endpointAndIdentifierValidation() {
        assertThrows(IllegalArgumentException.class, () -> new LoaderCatalog(temp, store, Map.of()).versions(Loader.FABRIC, "1.2"));
        assertThrows(IllegalArgumentException.class, () -> catalog.versions(Loader.FABRIC, "../1"));
        assertEquals("liteloader", LoaderCatalog.directoryName(Loader.LITELOADER));
        assertEquals("1.2+build", LoaderCatalog.segment("1.2+build"));
        assertThrows(IllegalArgumentException.class, () -> LoaderCatalog.segment("../x"));
    }
}
