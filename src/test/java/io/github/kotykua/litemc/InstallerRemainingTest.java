package io.github.kotykua.litemc;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class InstallerRemainingTest {
    @TempDir Path temp;

    @Test
    void infoDefaultsJavaAndRejectsMissingOrInvalidRequiredMetadata() throws Exception {
        assertEquals(new VersionInfo("v", "release", 8), installer().info(client("v")));
        assertEquals(new VersionInfo("v", "release", 21), installer().info(withJava(client("v"), 21)));
        assertTrue(assertThrows(IOException.class, () -> installer().info(new Metadata.Client(
                "v", null, "Main", Map.of(), null, List.of(), null, null, null, null, null)))
                .getMessage().contains("version type"));
        assertTrue(assertThrows(IOException.class, () -> installer().info(withJava(client("v"), 0)))
                .getMessage().contains("Invalid Java version"));
    }

    @Test
    void clientJarValidatesRequiredDownloadFieldsAndSafeTarget() throws Exception {
        Metadata.Client noDownloads = client("v");
        assertTrue(assertThrows(IOException.class, () -> installer().clientJar(noDownloads))
                .getMessage().contains("version downloads"));
        Metadata.Client noClient = withDownloads(noDownloads, Map.of());
        assertTrue(assertThrows(IOException.class, () -> installer().clientJar(noClient))
                .getMessage().contains("client download"));
        Metadata.Client invalid = withDownloads(noDownloads, Map.of("client", new Metadata.FileEntry(
                "ftp://example.invalid/client", null, "bad-checksum", null, null)));
        assertThrows(IOException.class, () -> installer().clientJar(invalid));
    }

    @Test
    void installRejectsMissingRequiredAndMalformedMetadataBeforeDownloading() throws Exception {
        Installer installer = installer();
        assertTrue(assertThrows(IOException.class, () -> installer.install(new Metadata.Client(
                "v", "release", null, Map.of(), null, List.of(), null, null, null, null, null), temp.resolve("game"), p -> {}))
                .getMessage().contains("main class"));
        assertTrue(assertThrows(IOException.class, () -> installer.install(withLibraries(client("v"), List.of(
                new Metadata.Library("com.example:thing:1", null,
                        List.of(new Metadata.Rule("maybe", null, null)), null, null, null, null, null))),
                temp.resolve("game"), p -> {})).getMessage().contains("Unknown Minecraft rule action"));

        Metadata.Library missingOutput = new Metadata.Library("optifine:OptiFine:1", null, null, null, null, null, null, null);
        assertInstanceOf(Installer.MissingInstallerOutput.class, assertThrows(IOException.class,
                () -> installer.install(withLibraries(client("v"), List.of(missingOutput)), temp.resolve("game"), p -> {})));

        Metadata.FileEntry artifact = new Metadata.FileEntry("http://127.0.0.1/a", "same.jar",
                "0000000000000000000000000000000000000000", 1L, null);
        Metadata.FileEntry conflicting = new Metadata.FileEntry("http://127.0.0.1/b", "same.jar",
                "1111111111111111111111111111111111111111", 1L, null);
        var first = new Metadata.Library("a:b:1", new Metadata.LibraryDownloads(artifact, null), null, null, null, null, null, null);
        var second = new Metadata.Library("a:b:2", new Metadata.LibraryDownloads(conflicting, null), null, null, null, null, null, null);
        assertTrue(assertThrows(IOException.class, () -> installer.install(withLibraries(client("v"), List.of(first, second)),
                temp.resolve("game"), p -> {})).getMessage().contains("Conflicting metadata"));
    }

    @Test
    void installRejectsMalformedAssetHash() throws Exception {
        HttpServer server = server();
        try {
            String index = "{\"objects\":{\"bad\":{\"hash\":\"not-a-hash\",\"size\":1}}}";
            byte[] bytes = index.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            String sha = sha1(bytes);
            server.createContext("/index", exchange -> {
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            var c = withDownloads(withAssetIndex(client("v"), new Metadata.AssetIndex("idx", uri(server, "/index").toString(), sha, (long) bytes.length)),
                    Map.of("client", new Metadata.FileEntry("http://127.0.0.1/client", null,
                            "0000000000000000000000000000000000000000", 1L, null)));
            IOException failure = assertThrows(IOException.class, () -> new Installer(temp.resolve("cache"),
                    new ArtifactStore(java.net.http.HttpClient.newHttpClient()), uri(server, "/assets/"),
                    new Platform("linux", "1", "amd64")).install(c, temp.resolve("game"), p -> {}));
            assertTrue(failure.getMessage().contains("Invalid asset checksum"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void listenerFailurePropagatesAfterSuccessfulDownloads() throws Exception {
        HttpServer server = server();
        try {
            byte[] index = "{\"objects\":{}}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] jar = "client".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            server.createContext("/index", exchange -> respond(exchange, index));
            server.createContext("/client", exchange -> respond(exchange, jar));
            var c = withAssetIndex(withDownloads(client("v"), Map.of("client", new Metadata.FileEntry(
                    uri(server, "/client").toString(), null, sha1(jar), (long) jar.length, null))),
                    new Metadata.AssetIndex("idx", uri(server, "/index").toString(), sha1(index), (long) index.length));
            IllegalStateException marker = new IllegalStateException("listener failed");
            IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> new Installer(temp.resolve("cache"),
                    new ArtifactStore(java.net.http.HttpClient.newHttpClient()), uri(server, "/assets/"),
                    new Platform("linux", "1", "amd64")).install(c, temp.resolve("game"), p -> { throw marker; }));
            assertSame(marker, thrown);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void installSupportsLocalNativeOutputAndMirrorsVirtualAndResourceAssetsWithLogging() throws Exception {
        HttpServer server = server();
        try {
            byte[] asset = "asset".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            String assetHash = sha1(asset);
            byte[] index = ("{\"virtual\":true,\"map_to_resources\":true,\"objects\":{\"icons/a\":{\"hash\":\"" + assetHash + "\",\"size\":5}}}")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] jar = "client".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] log = "log".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            server.createContext("/index", x -> respond(x, index));
            server.createContext("/client", x -> respond(x, jar));
            server.createContext("/assets/" + assetHash.substring(0, 2) + "/" + assetHash, x -> respond(x, asset));
            server.createContext("/log", x -> respond(x, log));
            Path cache = temp.resolve("cache");
            Path libs = cache.resolve("libraries");
            Files.createDirectories(libs);
            Path nativeJar = Files.writeString(libs.resolve("native.jar"), "native");
            var library = new Metadata.Library("example:native:1", new Metadata.LibraryDownloads(null,
                    Map.of("natives-linux-64", new Metadata.FileEntry(null, "native.jar", sha1(Files.readAllBytes(nativeJar)), 6L, null))),
                    null, Map.of("linux", "natives-linux-${arch}"), new Metadata.Extraction(List.of("META-INF/")), null, null, null);
            var c = new Metadata.Client("v", "release", "Main",
                    Map.of("client", new Metadata.FileEntry(uri(server, "/client").toString(), null, sha1(jar), (long) jar.length, null)),
                    new Metadata.AssetIndex("idx", uri(server, "/index").toString(), sha1(index), (long) index.length),
                    List.of(library), Map.of("client", new Metadata.Logging("-Dlogcfg=${path}",
                    new Metadata.FileEntry(uri(server, "/log").toString(), "log.xml", sha1(log), (long) log.length, "test/log.xml"))),
                    null, null, null, null);
            var events = new java.util.ArrayList<InstallProgress>();
            Installation result = new Installer(cache, new ArtifactStore(java.net.http.HttpClient.newHttpClient()),
                    uri(server, "/assets/"), new Platform("linux", "1", "amd64"))
                    .install(c, temp.resolve("game"), events::add);
            assertEquals(3, events.size());
            assertEquals(3, events.get(0).total());
            assertTrue(events.stream().allMatch(e -> e.completed() > 0));
            assertTrue(Files.isRegularFile(cache.resolve("assets/log_configs/test/log.xml")));
            assertEquals("asset", Files.readString(temp.resolve("cache/assets/virtual/idx/icons/a")));
            assertEquals("asset", Files.readString(temp.resolve("game/resources/icons/a")));
            var layoutField = Installation.class.getDeclaredField("layout");
            layoutField.setAccessible(true);
            Installation.Layout layout = (Installation.Layout) layoutField.get(result);
            assertEquals(List.of("META-INF/"), layout.natives().get(0).excluded());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void installHonorsCancellationDuringAssetMirroring() throws Exception {
        HttpServer server = server();
        try {
            byte[] asset = "x".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            String assetHash = sha1(asset);
            byte[] index = ("{\"virtual\":true,\"objects\":{\"a\":{\"hash\":\"" + assetHash + "\",\"size\":1}}}")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] jar = "c".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            server.createContext("/index", x -> respond(x, index));
            server.createContext("/client", x -> respond(x, jar));
            server.createContext("/assets/" + assetHash.substring(0, 2) + "/" + assetHash, x -> respond(x, asset));
            var c = new Metadata.Client("v", "release", "Main", Map.of("client", new Metadata.FileEntry(
                    uri(server, "/client").toString(), null, sha1(jar), 1L, null)),
                    new Metadata.AssetIndex("idx", uri(server, "/index").toString(), sha1(index), (long) index.length),
                    List.of(), null, null, null, null, null);
            InterruptedException interrupted = assertThrows(InterruptedException.class, () ->
                    new Installer(temp.resolve("cancel-cache"), new ArtifactStore(java.net.http.HttpClient.newHttpClient()),
                            uri(server, "/assets/"), new Platform("linux", "1", "amd64"))
                            .install(c, temp.resolve("cancel-game"), progress -> {
                                if (progress.completed() == progress.total()) {
                                    Thread.currentThread().interrupt();
                                }
                            }));
            assertNotNull(interrupted);
            assertFalse(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
            server.stop(0);
        }
    }

    private Installer installer() {
        return new Installer(temp.resolve("cache"), new ArtifactStore(java.net.http.HttpClient.newHttpClient()),
                URI.create("http://127.0.0.1/assets/"), new Platform("linux", "1", "amd64"));
    }
    private static Metadata.Client client(String id) {
        return new Metadata.Client(id, "release", "Main", null, null, List.of(), null, null, null, null, null);
    }
    private static Metadata.Client withJava(Metadata.Client c, int n) {
        return new Metadata.Client(c.id(), c.type(), c.mainClass(), c.downloads(), c.assetIndex(), c.libraries(), c.logging(), new Metadata.JavaVersion(n), c.arguments(), c.minecraftArguments(), c.inheritsFrom());
    }
    private static Metadata.Client withDownloads(Metadata.Client c, Map<String, Metadata.FileEntry> v) {
        return new Metadata.Client(c.id(), c.type(), c.mainClass(), v, c.assetIndex(), c.libraries(), c.logging(), c.javaVersion(), c.arguments(), c.minecraftArguments(), c.inheritsFrom());
    }
    private static Metadata.Client withLibraries(Metadata.Client c, List<Metadata.Library> v) {
        return new Metadata.Client(c.id(), c.type(), c.mainClass(), c.downloads(), c.assetIndex(), v, c.logging(), c.javaVersion(), c.arguments(), c.minecraftArguments(), c.inheritsFrom());
    }
    private static Metadata.Client withAssetIndex(Metadata.Client c, Metadata.AssetIndex v) {
        return new Metadata.Client(c.id(), c.type(), c.mainClass(), c.downloads(), v, c.libraries(), c.logging(), c.javaVersion(), c.arguments(), c.minecraftArguments(), c.inheritsFrom());
    }
    private static HttpServer server() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        return server;
    }
    private static URI uri(HttpServer s, String path) { return URI.create("http://127.0.0.1:" + s.getAddress().getPort() + path); }
    private static void respond(com.sun.net.httpserver.HttpExchange x, byte[] b) throws IOException {
        x.sendResponseHeaders(200, b.length); x.getResponseBody().write(b); x.close();
    }
    private static String sha1(byte[] bytes) throws Exception {
        return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes));
    }
}
