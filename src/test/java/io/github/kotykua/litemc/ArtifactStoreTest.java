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
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ArtifactStoreTest {
    @TempDir
    Path temp;

    private HttpServer server;
    private URI base;
    private ArtifactStore store;

    private static String hash(byte[] body, String algorithm) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(body));
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static void assertNoPartFiles(Path directory) throws IOException {
        try (var files = Files.list(directory)) {
            assertTrue(files.noneMatch(path -> path.getFileName().toString().endsWith(".part")));
        }
    }

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        store = new ArtifactStore(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build());
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void validatesDownloadDescriptorsAndHttpsUrls() throws Exception {
        Path target = temp.resolve("file.bin");
        assertEquals("a".repeat(40), ArtifactStore.download(target, "https://example.org/file", "A".repeat(40), 1L).checksum());
        assertThrows(IOException.class, () -> ArtifactStore.download(target, "https://example.org/file", null, null));
        assertThrows(IOException.class, () -> ArtifactStore.download(target, "https://example.org/file", "bad", null));
        assertThrows(IOException.class, () -> ArtifactStore.artifact(target, "http://example.org/file", null, null));
        assertThrows(IOException.class, () -> ArtifactStore.artifact(target, "file:///tmp/file", null, null));
        assertThrows(IOException.class, () -> ArtifactStore.artifact(target, "https://example.org/file", "x".repeat(39), null));
        assertThrows(IOException.class, () -> ArtifactStore.artifact(target, "https://example.org/file", null, -1L));
        assertThrows(IOException.class, () -> ArtifactStore.artifact(target, "not a uri", null, null));
        assertThrows(IOException.class, () -> ArtifactStore.artifact(target, null, null, null));
        assertDoesNotThrow(() -> ArtifactStore.artifact(target, base.resolve("file").toString(), null, null));
    }

    @Test
    void resolvesOnlySafeRelativeArtifactPaths() throws Exception {
        Path root = temp.resolve("root");
        assertEquals(root.resolve("a/b.jar"), ArtifactStore.resolve(root, "a/b.jar"));
        for (String bad : new String[]{null, "", ".", "a/./b", "../b", "a/../b", "/absolute", "a//b",
                "a\\b", "C:/file", "a\u0000b"}) {
            assertThrows(IOException.class, () -> ArtifactStore.resolve(root, bad), String.valueOf(bad));
        }
    }

    @Test
    void hashesFilesAndMatchesSizeSha1Md5AndUnhashedArtifacts() throws Exception {
        byte[] body = bytes("integrity");
        Path file = temp.resolve("hash.bin");
        Files.write(file, body);
        String sha1 = hash(body, "SHA-1");
        String md5 = hash(body, "MD5");
        assertEquals(sha1, ArtifactStore.hash(file, "SHA-1"));
        assertTrue(ArtifactStore.matches(file, new ArtifactStore.Download(file, base, sha1, (long) body.length)));
        assertTrue(ArtifactStore.matches(file, new ArtifactStore.Download(file, base, md5, (long) body.length)));
        assertFalse(ArtifactStore.matches(file, new ArtifactStore.Download(file, base, sha1, (long) body.length + 1)));
        assertFalse(ArtifactStore.matches(file, new ArtifactStore.Download(file, base, "0".repeat(40), (long) body.length)));
        assertTrue(ArtifactStore.matches(file, new ArtifactStore.Download(file, base, null, null)));
        Files.write(file, new byte[0]);
        assertFalse(ArtifactStore.matches(file, new ArtifactStore.Download(file, base, null, null)));
        assertFalse(ArtifactStore.matches(temp.resolve("missing"), new ArtifactStore.Download(file, base, null, null)));
        assertThrows(IOException.class, () -> ArtifactStore.hash(temp.resolve("missing"), "SHA-1"));
        assertThrows(IllegalStateException.class, () -> ArtifactStore.hash(file, "not-a-digest"));
    }

    @Test
    void matchesRejectsUnsupportedChecksumLength() throws Exception {
        byte[] body = bytes("integrity");
        Path file = temp.resolve("hash.bin");
        Files.write(file, body);
        IOException thrown = assertThrows(IOException.class,
                () -> ArtifactStore.matches(file, new ArtifactStore.Download(file, base, "abc", (long) body.length)));
        assertTrue(thrown.getMessage().contains("Unsupported checksum length"), thrown.getMessage());
    }

    @Test
    void readsTextAndReportsHttpFailures() throws Exception {
        route("/text", 200, bytes("ok"));
        route("/missing", 404, new byte[0]);
        assertEquals("ok", store.readText(base.resolve("text")));
        assertThrows(IOException.class, () -> store.readText(base.resolve("missing")));
    }

    @Test
    void refusesRedirectFromLoopbackToNonHttpsScheme() throws Exception {
        server.createContext("/redirect", exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("Location", "http://localhost:" + server.getAddress().getPort() + "/landed");
                exchange.sendResponseHeaders(302, -1);
            }
        });
        route("/landed", 200, bytes("not accepted"));
        assertThrows(IOException.class, () -> store.readText(base.resolve("redirect")));
    }

    @Test
    void ensureUsesVerifiedCacheAndRepairsCorruptionAtomically() throws Exception {
        byte[] body = bytes("good bytes");
        route("/download", 200, body);
        Path target = temp.resolve("cache/nested/file.bin");
        var download = ArtifactStore.download(target, base.resolve("download").toString(), hash(body, "SHA-1"), (long) body.length);
        assertTrue(store.ensure(download));
        assertArrayEquals(body, Files.readAllBytes(target));
        assertFalse(store.ensure(download));
        Files.write(target, bytes("corrupt"));
        assertTrue(store.ensure(download));
        assertArrayEquals(body, Files.readAllBytes(target));
        assertNoPartFiles(target.getParent());
    }

    @Test
    void fetchRunsVerifierAndNeverReplacesTargetOnChecksumFailure() throws Exception {
        byte[] old = bytes("old"), body = bytes("downloaded");
        Path target = temp.resolve("file.bin");
        Files.write(target, old);
        route("/payload", 200, body);
        var wrong = ArtifactStore.download(target, base.resolve("payload").toString(), "0".repeat(40), null);
        assertThrows(IOException.class, () -> store.ensure(wrong));
        assertArrayEquals(old, Files.readAllBytes(target));
        var correct = ArtifactStore.download(target, base.resolve("payload").toString(), hash(body, "SHA-1"), null);
        AtomicInteger verificationCalls = new AtomicInteger();
        store.fetch(correct, (file, response) -> {
            verificationCalls.incrementAndGet();
            assertTrue(Files.isRegularFile(file));
            assertEquals(200, response.statusCode());
        });
        assertEquals(1, verificationCalls.get());
        assertArrayEquals(body, Files.readAllBytes(target));
    }

    @Test
    void nonRetryableHttpErrorStopsAfterOneAttemptAndRetryableErrorEventuallySucceeds() throws Exception {
        AtomicInteger misses = new AtomicInteger();
        server.createContext("/not-found", exchange -> {
            misses.incrementAndGet();
            try (exchange) {
                exchange.sendResponseHeaders(404, -1);
            }
        });
        Path target = temp.resolve("failure.bin");
        var noFile = ArtifactStore.artifact(target, base.resolve("not-found").toString(), null, null);
        assertThrows(IOException.class, () -> store.ensure(noFile));
        assertEquals(1, misses.get());

        byte[] body = bytes("eventually");
        AtomicInteger attempts = new AtomicInteger();
        server.createContext("/retry", exchange -> {
            int count = attempts.incrementAndGet();
            try (exchange) {
                if (count < 3) {
                    exchange.sendResponseHeaders(503, -1);
                } else {
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
            }
        });
        var retry = ArtifactStore.download(target, base.resolve("retry").toString(), hash(body, "SHA-1"), null);
        assertTrue(store.ensure(retry));
        assertEquals(3, attempts.get());
        assertArrayEquals(body, Files.readAllBytes(target));
    }

    @Test
    void mirrorsCopiesAndAtomicallyWritesFiles() throws Exception {
        byte[] body = bytes("source");
        Path source = temp.resolve("source.bin");
        Path mirror = temp.resolve("mirror/target.bin");
        Files.write(source, body);
        var descriptor = new ArtifactStore.Download(source, base, hash(body, "SHA-1"), (long) body.length);
        ArtifactStore.mirror(descriptor, mirror);
        assertArrayEquals(body, Files.readAllBytes(mirror));
        ArtifactStore.mirror(descriptor, mirror);
        Path copy = temp.resolve("copy/nested/file");
        ArtifactStore.copy(source, copy);
        assertArrayEquals(body, Files.readAllBytes(copy));
        ArtifactStore.writeText(temp.resolve("text/deep/value.txt"), "saved");
        assertEquals("saved", Files.readString(temp.resolve("text/deep/value.txt")));
        assertNoPartFiles(mirror.getParent());
    }

    @Test
    void ensureMavenFetchesAndPersistsChecksumThenReusesIt() throws Exception {
        byte[] body = bytes("maven artifact");
        String sha1 = hash(body, "SHA-1");
        route("/artifact.jar", 200, body);
        route("/artifact.jar.sha1", 200, bytes(sha1 + "  artifact.jar\n"));
        Path target = temp.resolve("maven/artifact.jar");
        var artifact = ArtifactStore.artifact(target, base.resolve("artifact.jar").toString(), null, (long) body.length);
        assertTrue(store.ensureMaven(artifact));
        assertEquals(sha1, Files.readString(target.resolveSibling("artifact.jar.litemc.sha1")));
        assertFalse(store.ensureMaven(artifact));
        assertArrayEquals(body, Files.readAllBytes(target));
    }

    @Test
    void ensureMavenRejectsInvalidLocalSidecarAndMissingRemoteChecksum() throws Exception {
        Path target = temp.resolve("artifact.jar");
        var artifact = ArtifactStore.artifact(target, base.resolve("missing.jar").toString(), null, null);
        Path sidecar = target.resolveSibling("artifact.jar.litemc.sha1");
        Files.writeString(sidecar, "bad");
        assertThrows(IOException.class, () -> store.ensureMaven(artifact));
        Files.delete(sidecar);
        route("/missing.jar.sha1", 404, new byte[0]);
        assertThrows(IOException.class, () -> store.ensureMaven(artifact));
        assertFalse(Files.exists(target));
    }

    @Test
    void ensureMavenReusesMatchingLocalArtifactAndPropagatesNon404SidecarFailures() throws Exception {
        byte[] body = bytes("already trusted");
        Path target = temp.resolve("local/artifact.jar");
        Files.createDirectories(target.getParent());
        Files.write(target, body);
        var artifact = ArtifactStore.artifact(target, base.resolve("unused.jar").toString(), null, (long) body.length);
        assertFalse(store.ensureMaven(artifact));

        route("/broken.jar.sha1", 500, new byte[0]);
        var failing = ArtifactStore.artifact(temp.resolve("missing/broken.jar"),
                base.resolve("broken.jar").toString(), null, null);
        IOException failure = assertThrows(IOException.class, () -> store.ensureMaven(failing));
        assertTrue(failure.getMessage().contains("HTTP 500"), failure.getMessage());
        assertFalse(Files.exists(failing.target()));
    }

    @Test
    void refusesMavenArtifactWhenChecksumSidecarIsMissing() throws Exception {
        byte[] unverifiedArtifact = {1, 2, 3, 4};
        route("/artifact.jar", 200, unverifiedArtifact);
        Path target = temp.resolve("artifact.jar");
        var artifact = ArtifactStore.artifact(target, base.resolve("artifact.jar").toString(), null, null);
        assertThrows(IOException.class, () -> store.ensureMaven(artifact));
        assertFalse(Files.exists(target));
    }

    @Test
    void ensureLiteLoaderRejectsNonRedirectResolverStatus() throws Exception {
        server.createContext("/lite-404", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(404, -1);
            }
        });
        var download = new ArtifactStore.Download(temp.resolve("lite/not.jar"), base.resolve("lite-404"),
                "0".repeat(32), null);
        IOException failure = assertThrows(IOException.class, () -> store.ensureLiteLoader(download));
        assertTrue(failure.getMessage().contains("HTTP 404"), failure.getMessage());
        assertFalse(Files.exists(download.target()));
    }

    @Test
    void ensureLiteLoaderAcceptsAlreadyVerifiedCacheAndRejectsUntrustedRedirect() throws Exception {
        byte[] body = bytes("lite loader");
        Path cached = temp.resolve("cached.jar");
        Files.write(cached, body);
        var cachedDownload = new ArtifactStore.Download(cached, base.resolve("unused"), hash(body, "MD5"), (long) body.length);
        assertDoesNotThrow(() -> store.ensureLiteLoader(cachedDownload));

        server.createContext("/lite-redirect", exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("Location", "https://attacker.invalid/payload");
                exchange.sendResponseHeaders(302, -1);
            }
        });
        Path target = temp.resolve("not-downloaded.jar");
        var download = new ArtifactStore.Download(target, base.resolve("lite-redirect"), "0".repeat(32), null);
        assertThrows(IOException.class, () -> store.ensureLiteLoader(download));
        assertFalse(Files.exists(target));
    }

    @Test
    void liteLoaderRedirectChainFollowsWhitelistedHttpsHostsAndDownloadsVerifiedArtifact() throws Exception {
        byte[] body = bytes("lite loader artifact");
        String md5 = hash(body, "MD5");
        List<String> requests = Collections.synchronizedList(new ArrayList<>());
        StubHttpClient client = new StubHttpClient(request -> {
            String uri = request.uri().toString();
            requests.add(request.method() + " " + uri);
            if (request.method().equals("HEAD") && uri.equals("https://dl.liteloader.com/old.jar")) {
                return StubHttpClient.Reply.redirect(302, "https://redirector.liteloader.com/next.jar?rev=7");
            }
            if (request.method().equals("HEAD") && uri.equals("https://redirector.liteloader.com/next.jar?rev=7")) {
                return StubHttpClient.Reply.redirect(302, "https://dl.liteloader.com/final/path.jar");
            }
            if (request.method().equals("HEAD") && uri.equals("https://dl.liteloader.com/final/path.jar")) {
                return StubHttpClient.Reply.status(200);
            }
            if (request.method().equals("GET") && uri.equals("https://dl.liteloader.com/final/path.jar")) {
                return StubHttpClient.Reply.ok(body);
            }
            return StubHttpClient.Reply.status(500);
        });
        Path target = temp.resolve("lite/redirected.jar");
        var download = new ArtifactStore.Download(target, URI.create("https://dl.liteloader.com/old.jar"),
                md5, (long) body.length);

        new ArtifactStore(client).ensureLiteLoader(download);

        assertArrayEquals(body, Files.readAllBytes(target));
        assertEquals(List.of(
                "HEAD https://dl.liteloader.com/old.jar",
                "HEAD https://redirector.liteloader.com/next.jar?rev=7",
                "HEAD https://dl.liteloader.com/final/path.jar",
                "GET https://dl.liteloader.com/final/path.jar"), requests);
    }

    @Test
    void liteLoaderRejectsTooManyRedirectsAndUnexpectedRedirectTargets() throws Exception {
        Path target = temp.resolve("lite/loop.jar");
        var download = new ArtifactStore.Download(target, URI.create("https://dl.liteloader.com/start.jar"),
                "0".repeat(32), null);
        StubHttpClient loop = new StubHttpClient(
                request -> StubHttpClient.Reply.redirect(302, "https://dl.liteloader.com/loop.jar"));
        IOException tooMany = assertThrows(IOException.class, () -> new ArtifactStore(loop).ensureLiteLoader(download));
        assertTrue(tooMany.getMessage().contains("Too many LiteLoader download redirects"), tooMany.getMessage());

        for (String location : List.of("https://user@dl.liteloader.com/evil.jar", "file:/tmp/evil.jar",
                "https://attacker.example/evil.jar")) {
            StubHttpClient redirect = new StubHttpClient(request -> StubHttpClient.Reply.redirect(302, location));
            IOException failure = assertThrows(IOException.class,
                    () -> new ArtifactStore(redirect).ensureLiteLoader(download), location);
            assertTrue(failure.getMessage().contains("Unexpected LiteLoader download host"),
                    location + ": " + failure.getMessage());
        }
        assertFalse(Files.exists(target));
    }

    @Test
    void liteLoaderTreatsNonRedirectStatusesAndMissingLocationAsHttpFailures() throws Exception {
        Path target = temp.resolve("lite/status.jar");
        var download = new ArtifactStore.Download(target, URI.create("https://dl.liteloader.com/start.jar"),
                "0".repeat(32), null);

        StubHttpClient notModified = new StubHttpClient(request -> StubHttpClient.Reply.status(204));
        IOException shortStatus = assertThrows(IOException.class,
                () -> new ArtifactStore(notModified).ensureLiteLoader(download));
        assertTrue(shortStatus.getMessage().contains("HTTP 204"), shortStatus.getMessage());

        StubHttpClient missingLocation = new StubHttpClient(request -> StubHttpClient.Reply.status(302));
        IOException noLocation = assertThrows(IOException.class,
                () -> new ArtifactStore(missingLocation).ensureLiteLoader(download));
        assertTrue(noLocation.getMessage().contains("HTTP 302"), noLocation.getMessage());
        assertFalse(Files.exists(target));
    }

    @Test
    void copyAndWriteTextFallBackWhenAtomicMoveIsNotSupported() throws Exception {
        SimulatedAtomicMoveFileSystem filesystem = new SimulatedAtomicMoveFileSystem();
        Path realSource = Files.writeString(temp.resolve("source.bin"), "source");
        Path source = filesystem.wrap(realSource);
        Path copy = filesystem.getPath(temp.toString()).resolve("copy/nested/file.bin");

        ArtifactStore.copy(source, copy);

        assertEquals("source", Files.readString(temp.resolve("copy/nested/file.bin")));

        Path written = filesystem.getPath(temp.toString()).resolve("text/deep/value.txt");
        ArtifactStore.writeText(written, "saved");

        assertEquals("saved", Files.readString(temp.resolve("text/deep/value.txt")));
        try (var files = Files.list(temp.resolve("copy/nested"))) {
            assertTrue(files.noneMatch(path -> path.getFileName().toString().endsWith(".part")));
        }
    }

    private void route(String path, int status, byte[] body) {
        server.createContext(path, exchange -> {
            try (exchange) {
                if (status == 200) {
                    exchange.sendResponseHeaders(status, body.length);
                    exchange.getResponseBody().write(body);
                } else {
                    exchange.sendResponseHeaders(status, -1);
                }
            }
        });
    }
}
