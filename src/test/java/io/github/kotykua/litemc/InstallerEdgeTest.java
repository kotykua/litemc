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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class InstallerEdgeTest {
    @TempDir
    Path temp;

    private HttpServer server;
    private URI base;
    private byte[] index;
    private byte[] jar;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        index = "{\"objects\":{}}".getBytes(StandardCharsets.UTF_8);
        jar = "client".getBytes(StandardCharsets.UTF_8);
        route("/index", index);
        route("/client", jar);
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void missingMavenLibraryDownloadsFromDefaultMinecraftLibrariesRepository() throws Exception {
        byte[] remote = "official library".getBytes(StandardCharsets.UTF_8);
        String sha1Remote = sha1(remote);
        List<String> requested = new java.util.concurrent.CopyOnWriteArrayList<>();
        Installer stub = new Installer(temp.resolve("cache"), new ArtifactStore(new StubHttpClient(request -> {
            String uri = request.uri().toString();
            requested.add(uri);
            if (uri.endsWith("/index")) return StubHttpClient.Reply.ok(index);
            if (uri.endsWith("/client")) return StubHttpClient.Reply.ok(jar);
            if (uri.equals("https://libraries.minecraft.net/com/example/remote/1/remote-1.jar")) {
                return StubHttpClient.Reply.ok(remote);
            }
            return StubHttpClient.Reply.status(404);
        })), base.resolve("assets/"), new Platform("linux", "1", "amd64"));
        var library = new Metadata.Library("com.example:remote:1", null, null, null, null, null,
                sha1Remote, (long) remote.length);

        Installation installed = stub.install(client(List.of(library)), temp.resolve("game-default"), p -> {});

        Path target = temp.resolve("cache/libraries/com/example/remote/1/remote-1.jar");
        assertArrayEquals(remote, Files.readAllBytes(target));
        assertTrue(requested.contains("https://libraries.minecraft.net/com/example/remote/1/remote-1.jar"),
                requested.toString());
        assertTrue(layout(installed).classpath().contains(target.toAbsolutePath().normalize()));
    }

    @Test
    void unexpectedHttpClientFailureInWorkerIsWrappedAsIoException() throws Exception {
        Installer stub = new Installer(temp.resolve("cache"), new ArtifactStore(new StubHttpClient(request -> {
            String uri = request.uri().toString();
            if (uri.endsWith("/index")) return StubHttpClient.Reply.ok(index);
            if (uri.endsWith("/client")) return StubHttpClient.Reply.ok(jar);
            if (uri.startsWith("https://libraries.minecraft.net/")) {
                return StubHttpClient.Reply.failure(new IllegalStateException("client exploded"));
            }
            return StubHttpClient.Reply.status(404);
        })), base.resolve("assets/"), new Platform("linux", "1", "amd64"));
        var library = new Metadata.Library("com.example:remote:1", null, null, null, null, null,
                "a".repeat(40), 1L);

        IOException failure = assertThrows(IOException.class,
                () -> stub.install(client(List.of(library)), temp.resolve("game-explode"), p -> {}));

        assertEquals("Failed to prepare Minecraft files", failure.getMessage());
        assertInstanceOf(IllegalStateException.class, failure.getCause());
        assertEquals("client exploded", failure.getCause().getMessage());
    }

    @Test
    void cleanupVisitorPropagatesDirectoryFailureWhichBestEffortCleanupIgnores() throws Exception {
        Class<?> visitorType = Class.forName("io.github.kotykua.litemc.Installation$1");
        var constructor = visitorType.getDeclaredConstructor();
        constructor.setAccessible(true);
        Object visitor = constructor.newInstance();
        var postVisit = visitorType.getDeclaredMethod("postVisitDirectory", Path.class, IOException.class);
        postVisit.setAccessible(true);
        IOException failure = new IOException("directory iteration failed");

        var thrown = assertThrows(java.lang.reflect.InvocationTargetException.class,
                () -> postVisit.invoke(visitor, temp, failure));

        assertSame(failure, thrown.getCause());
    }

    private void route(String path, byte[] body) {
        server.createContext(path, exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
    }

    private static String sha1(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes));
    }

    private Installer installer() {
        return new Installer(temp.resolve("cache"), new ArtifactStore(HttpClient.newHttpClient()),
                base.resolve("assets/"), new Platform("linux", "1", "amd64"));
    }

    private Metadata.Client client(List<Metadata.Library> libraries) throws Exception {
        return new Metadata.Client("v", "release", "Main",
                Map.of("client", new Metadata.FileEntry(base.resolve("client").toString(), null, sha1(jar), (long) jar.length, null)),
                new Metadata.AssetIndex("idx", base.resolve("index").toString(), sha1(index), (long) index.length),
                libraries, null, null, null, null, null);
    }

    private static Installation.Layout layout(Installation installation) throws Exception {
        var field = Installation.class.getDeclaredField("layout");
        field.setAccessible(true);
        return (Installation.Layout) field.get(installation);
    }

    @Test
    void nativeLibraryWithoutExtractionRulesHasNoExclusionsAndFallsBackToAssetsDirectory() throws Exception {
        Path libs = Files.createDirectories(temp.resolve("cache/libraries"));
        Path nativeJar = Files.writeString(libs.resolve("native.jar"), "native");
        var library = new Metadata.Library("example:native:1", new Metadata.LibraryDownloads(null,
                Map.of("natives-64", new Metadata.FileEntry(null, "native.jar", sha1(Files.readAllBytes(nativeJar)), 6L, null))),
                null, Map.of("linux", "natives-${arch}"), null, null, null, null);

        Installation installed = installer().install(client(List.of(library)), temp.resolve("game"), p -> {});

        Installation.Layout layout = layout(installed);
        assertEquals(1, layout.natives().size());
        assertEquals(List.of(), layout.natives().get(0).excluded());
        assertEquals(temp.resolve("cache/assets").toAbsolutePath().normalize(), layout.gameAssets().toAbsolutePath().normalize());
    }

    @Test
    void mappedResourcesBecomeGameAssetsDirectory() throws Exception {
        byte[] asset = "resource".getBytes(StandardCharsets.UTF_8);
        String hash = sha1(asset);
        route("/assets/" + hash.substring(0, 2) + "/" + hash, asset);
        byte[] resourceIndex = ("{\"map_to_resources\":true,\"objects\":{\"pack/a.txt\":{\"hash\":\"" + hash
                + "\",\"size\":" + asset.length + "}}}").getBytes(StandardCharsets.UTF_8);
        route("/resource-index", resourceIndex);
        var client = new Metadata.Client("v", "release", "Main",
                Map.of("client", new Metadata.FileEntry(base.resolve("client").toString(), null, sha1(jar), (long) jar.length, null)),
                new Metadata.AssetIndex("ridx", base.resolve("resource-index").toString(), sha1(resourceIndex), (long) resourceIndex.length),
                List.of(), null, null, null, null, null);
        Path game = temp.resolve("game");

        Installation installed = installer().install(client, game, p -> {});

        assertEquals("resource", Files.readString(game.resolve("resources/pack/a.txt")));
        assertEquals(game.resolve("resources").toAbsolutePath().normalize(),
                layout(installed).gameAssets().toAbsolutePath().normalize());
    }

    @Test
    void downloadFailureDuringParallelFetchPropagatesOriginalIoException() throws Exception {
        byte[] wrong = "wrong".getBytes(StandardCharsets.UTF_8);
        route("/bad-client", wrong);
        var client = new Metadata.Client("v", "release", "Main",
                Map.of("client", new Metadata.FileEntry(base.resolve("bad-client").toString(), null,
                        "0".repeat(40), (long) wrong.length, null)),
                new Metadata.AssetIndex("idx", base.resolve("index").toString(), sha1(index), (long) index.length),
                List.of(), null, null, null, null, null);

        IOException failure = assertThrows(IOException.class,
                () -> installer().install(client, temp.resolve("bad-game"), p -> {}));

        assertTrue(failure.getMessage().contains("Could not download"), failure.getMessage());
    }

    @Test
    void cleanupFailureDuringNativeDirectoryRemovalIsIgnored() throws Exception {
        Path root = Files.createDirectories(temp.resolve("cleanup/root"));
        Path locked = Files.createDirectories(root.resolve("locked"));
        Path file = Files.writeString(locked.resolve("file.txt"), "data");
        Files.setPosixFilePermissions(locked, java.nio.file.attribute.PosixFilePermissions.fromString("--x--x--x"));
        try {
            var method = Installation.class.getDeclaredMethod("cleanDirectory", Path.class);
            method.setAccessible(true);
            assertDoesNotThrow(() -> method.invoke(null, root));
            assertTrue(Files.exists(file), "failed cleanup must be best-effort and leave files in place");
        } finally {
            Files.setPosixFilePermissions(locked, java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    @Test
    void missingLocalClassifierIsReportedAsMissingInstallerOutput() throws Exception {
        var library = new Metadata.Library("example:native:1", new Metadata.LibraryDownloads(null,
                Map.of("natives-64", new Metadata.FileEntry(null, "missing-directory/missing.jar",
                        "0".repeat(40), 1L, null))),
                null, Map.of("linux", "natives-${arch}"), null, null, null, null);

        Installer.MissingInstallerOutput failure = assertInstanceOf(Installer.MissingInstallerOutput.class,
                assertThrows(IOException.class, () -> installer().install(client(List.of(library)), temp.resolve("game"), p -> {})));
        assertTrue(failure.getMessage().contains("did not produce"));
    }

    @Test
    void existingLocalMavenLibraryIsReusedWithoutDownloading() throws Exception {
        Path artifact = Files.createDirectories(temp.resolve("cache/libraries/com/example/local/1"))
                .resolve("local-1.jar");
        Files.writeString(artifact, "local artifact");
        var library = new Metadata.Library("com.example:local:1", null, null, null, null, null, null, null);

        Installation installed = installer().install(client(List.of(library)), temp.resolve("game"), p -> {});

        assertTrue(layout(installed).classpath().stream().anyMatch(path -> path.toAbsolutePath().normalize()
                .equals(artifact.toAbsolutePath().normalize())));
    }

    @Test
    void mavenRepositoryWithoutTrailingSlashDownloadsArtifactAndChecksumSidecar() throws Exception {
        byte[] artifact = "remote artifact".getBytes(StandardCharsets.UTF_8);
        String path = "/repo/com/example/remote/1/remote-1.jar";
        route(path, artifact);
        route(path + ".sha1", sha1(artifact).getBytes(StandardCharsets.UTF_8));
        var library = new Metadata.Library("com.example:remote:1", null, null, null, null,
                base.resolve("repo").toString(), null, null);

        Installation installed = installer().install(client(List.of(library)), temp.resolve("game"), p -> {});

        Path downloaded = temp.resolve("cache/libraries/com/example/remote/1/remote-1.jar");
        assertArrayEquals(artifact, Files.readAllBytes(downloaded));
        assertTrue(layout(installed).classpath().contains(downloaded.toAbsolutePath().normalize()));
    }
}
