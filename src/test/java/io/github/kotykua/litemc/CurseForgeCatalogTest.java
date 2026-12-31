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
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class CurseForgeCatalogTest {
    @TempDir
    Path cache;

    private HttpServer server;
    private URI api;
    private CurseForgeCatalog catalog;

    private static String sha1(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(data));
    }

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        api = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        var store = new ArtifactStore(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build());
        catalog = new CurseForgeCatalog(store, api, "test-key");
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private void route(String path, String body) {
        server.createContext(path, exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                byte[] bodyBytes = body.getBytes(UTF_8);
                exchange.sendResponseHeaders(200, bodyBytes.length);
                exchange.getResponseBody().write(bodyBytes);
            }
        });
    }

    private void file(String path, byte[] body) {
        server.createContext(path, exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
    }

    private String searchJson(long id, String name, String slug, int classId) {
        return """
                {"data":[{"id":%d,"name":"%s","slug":"%s","gameId":432,"classId":%d}]}
                """.formatted(id, name, slug, classId);
    }

    private String fileJson(long id, long modId, String fileName, String url, byte[] data) throws Exception {
        return """
                {"data":[{"id":%d,"modId":%d,"fileName":"%s","releaseType":1,
                  "gameVersions":["1.20.1"],"isAvailable":true,"isServerPack":false,
                  "hashes":[{"algo":1,"value":"%s"}],
                  "fileLength":%d,"downloadUrl":"%s"}]}
                """.formatted(id, modId, fileName, sha1(data), data.length, url);
    }

    private void routeProject(String slug, long id, int classId, String files) {
        server.createContext("/mods/search", exchange -> {
            try (exchange) {
                String query = exchange.getRequestURI().getQuery();
                byte[] body = (query != null && query.contains("slug=" + slug)
                        ? searchJson(id, "Project", slug, classId)
                        : "{\"data\":[]}").getBytes(UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.createContext("/mods/" + id + "/files", exchange -> {
            try (exchange) {
                byte[] body = files.getBytes(UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
    }

    @Test
    void listsProjectsOfRequestedClass() throws Exception {
        route("/mods/search", searchJson(238222, "Sodium", "sodium", 6));
        List<CurseForgeProject> projects = catalog.projects("mod");
        assertEquals(1, projects.size());
        assertEquals(new CurseForgeProject("238222", "Sodium", "sodium", 432, 6), projects.get(0));
    }

    @Test
    void requestFiltersByGameAndClass() throws Exception {
        var query = new AtomicReference<String>();
        server.createContext("/mods/search", exchange -> {
            try (exchange) {
                query.set(exchange.getRequestURI().getQuery());
                byte[] body = "{\"data\":[]}".getBytes(UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });

        catalog.projects("shader");
        assertNotNull(query.get());
        assertTrue(query.get().contains("gameId=432"), query.get());
        assertTrue(query.get().contains("classId=6552"), query.get());
        assertFalse(query.get().contains("searchFilter="), query.get());
    }

    @Test
    void requestIncludesSearchQuery() throws Exception {
        var query = new AtomicReference<String>();
        server.createContext("/mods/search", exchange -> {
            try (exchange) {
                query.set(exchange.getRequestURI().getQuery());
                byte[] body = "{\"data\":[]}".getBytes(UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });

        catalog.projects("mod", "sodium");
        assertNotNull(query.get());
        assertTrue(query.get().contains("searchFilter=sodium"), query.get());
        assertTrue(query.get().contains("gameId=432"), query.get());
        assertTrue(query.get().contains("classId=6"), query.get());

        catalog.projects("mod", "   ");
        assertFalse(query.get().contains("searchFilter="), query.get());
    }

    @Test
    void sendsApiKeyHeader() throws Exception {
        var key = new AtomicReference<String>();
        server.createContext("/mods/search", exchange -> {
            try (exchange) {
                key.set(exchange.getRequestHeaders().getFirst("x-api-key"));
                byte[] body = "{\"data\":[]}".getBytes(UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });

        catalog.projects("mod");
        assertEquals("test-key", key.get());
    }

    @Test
    void rejectsUnknownClass() {
        assertThrows(IllegalArgumentException.class, () -> catalog.projects("modloader"));
        assertThrows(IllegalArgumentException.class, () -> catalog.projects(null));
    }

    @Test
    void listsFilesThatSupportTheMinecraftVersion() throws Exception {
        byte[] data = "sodium-bytes".getBytes(UTF_8);
        routeProject("sodium", 238222, 6, """
                {"data":[
                  {"id":5,"modId":238222,"fileName":"sodium-1.20.1.jar","releaseType":1,
                   "gameVersions":["1.20.1"],"isAvailable":true,"isServerPack":false,
                   "hashes":[{"algo":1,"value":"%s"}],"fileLength":%d,"downloadUrl":null},
                  {"id":6,"modId":238222,"fileName":"sodium-1.19.jar","releaseType":1,
                   "gameVersions":["1.19"],"isAvailable":true,"isServerPack":false,
                   "hashes":[{"algo":1,"value":"%s"}],"fileLength":1,"downloadUrl":null},
                  {"id":7,"modId":238222,"fileName":"sodium-serverpack.zip","releaseType":1,
                   "gameVersions":["1.20.1"],"isAvailable":true,"isServerPack":true,
                   "hashes":[{"algo":1,"value":"%s"}],"fileLength":1,"downloadUrl":null},
                  {"id":8,"modId":238222,"fileName":"sodium-removed.jar","releaseType":1,
                   "gameVersions":["1.20.1"],"isAvailable":false,"isServerPack":false,
                   "hashes":[{"algo":1,"value":"%s"}],"fileLength":1,"downloadUrl":null}
                ]}
                """.formatted(sha1(data), data.length, "0".repeat(40), "0".repeat(40), "0".repeat(40)));

        List<CurseForgeFile> files = catalog.files("mod", "sodium", "1.20.1");
        assertEquals(1, files.size());
        CurseForgeFile file = files.get(0);
        assertEquals(5, file.id());
        assertEquals(238222, file.modId());
        assertEquals("sodium-1.20.1.jar", file.fileName());
        assertNull(file.downloadUrl());
        assertEquals(sha1(data), file.sha1());
        assertEquals((long) data.length, file.size());
    }

    @Test
    void keepsFilesWithoutDeclaredGameVersions() throws Exception {
        byte[] data = "pack-bytes".getBytes(UTF_8);
        routeProject("my-pack", 7654321, 4471, """
                {"data":[{"id":9,"modId":7654321,"fileName":"pack.zip","releaseType":1,
                  "gameVersions":[],"isAvailable":true,"isServerPack":false,
                  "fileLength":%d,"downloadUrl":null}]}
                """.formatted(data.length));

        List<CurseForgeFile> files = catalog.files("modpack", "my-pack", "1.20.1");
        assertEquals(1, files.size());
        assertEquals("pack.zip", files.get(0).fileName());
        assertTrue(files.get(0).gameVersions().isEmpty());
    }

    @Test
    void resolvesDownloadUrlThroughTheApiWhenTheFileHasNone() throws Exception {
        server.createContext("/mods/238222/files/5/download-url", exchange -> {
            try (exchange) {
                byte[] body = "{\"data\":\"https://media.forgecdn.net/files/sodium.jar\"}".getBytes(UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });

        CurseForgeFile file = new CurseForgeFile(5, 238222, "sodium.jar", "release", List.of("1.20.1"),
                true, false, null, null, null, 1L);
        assertEquals("https://media.forgecdn.net/files/sodium.jar", catalog.downloadUrl(file));
    }

    @Test
    void installsFilesIntoClassFolder() throws Exception {
        byte[] data = "sodium-bytes".getBytes(UTF_8);
        file("/files/sodium.jar", data);
        routeProject("sodium", 238222, 6, fileJson(5, 238222, "sodium-1.20.1.jar",
                api.resolve("files/sodium.jar").toString(), data));

        var progress = new ArrayList<InstallProgress>();
        List<CurseForgeFile> files = catalog.files("mod", "sodium", "1.20.1");
        List<Path> installed = catalog.install("mod", files, cache.resolve("game"), progress::add);
        assertEquals(List.of(cache.resolve("game/mods/sodium-1.20.1.jar")), installed);
        assertArrayEquals(data, Files.readAllBytes(installed.get(0)));
        assertEquals(1, progress.size());
        InstallProgress last = progress.get(progress.size() - 1);
        assertEquals(1, last.completed());
        assertEquals(1, last.total());
        assertTrue(last.downloaded());

        // Idempotent: existing file matching the checksum is reused.
        installed = catalog.install("mod", files, cache.resolve("game"), progress::add);
        assertFalse(progress.get(progress.size() - 1).downloaded());
    }

    @Test
    void installsIntoTheFolderOfEachClass() throws Exception {
        byte[] data = "pack-bytes".getBytes(UTF_8);
        file("/files/pack.zip", data);
        CurseForgeFile file = new CurseForgeFile(5, 1, "pack.zip", "release", List.of(),
                true, false, api.resolve("files/pack.zip").toString(), sha1(data), null, (long) data.length);

        assertEquals(cache.resolve("game/mods/pack.zip"),
                catalog.install("mod", List.of(file), cache.resolve("game"), p -> {
                }).get(0));
        assertEquals(cache.resolve("game/modpacks/pack.zip"),
                catalog.install("modpack", List.of(file), cache.resolve("game"), p -> {
                }).get(0));
        assertEquals(cache.resolve("game/resourcepacks/pack.zip"),
                catalog.install("resourcepack", List.of(file), cache.resolve("game"), p -> {
                }).get(0));
        assertEquals(cache.resolve("game/shaderpacks/pack.zip"),
                catalog.install("shader", List.of(file), cache.resolve("game"), p -> {
                }).get(0));
        assertEquals(cache.resolve("game/worlds/pack.zip"),
                catalog.install("world", List.of(file), cache.resolve("game"), p -> {
                }).get(0));
        assertEquals(cache.resolve("game/datapacks/pack.zip"),
                catalog.install("datapack", List.of(file), cache.resolve("game"), p -> {
                }).get(0));
    }

    @Test
    void installsFileWithoutChecksum() throws Exception {
        byte[] data = "no-checksum".getBytes(UTF_8);
        file("/files/nosum.jar", data);
        CurseForgeFile file = new CurseForgeFile(5, 1, "nosum.jar", null, List.of(),
                true, false, api.resolve("files/nosum.jar").toString(), null, null, (long) data.length);

        List<Path> installed = catalog.install("mod", List.of(file), cache.resolve("game"), p -> {
        });
        assertArrayEquals(data, Files.readAllBytes(installed.get(0)));
    }

    @Test
    void rejectsTraversingFileName() {
        CurseForgeFile file = new CurseForgeFile(5, 1, "../evil.jar", "release", List.of(),
                true, false, api.resolve("files/evil.jar").toString(), null, null, 1L);
        IOException failure = assertThrows(IOException.class,
                () -> catalog.install("mod", List.of(file), cache.resolve("game"), p -> {
                }));
        assertEquals("Invalid Minecraft file path: ../evil.jar", failure.getMessage());
    }

    @Test
    void rejectsDisallowedDownloadHost() {
        CurseForgeFile file = new CurseForgeFile(5, 1, "evil.jar", "release", List.of(),
                true, false, "https://evil.example.com/evil.jar", null, null, 1L);
        IOException failure = assertThrows(IOException.class,
                () -> catalog.install("mod", List.of(file), cache.resolve("game"), p -> {
                }));
        assertTrue(failure.getMessage().contains("Download host is not allowed"));
    }

    @Test
    void rejectsUnknownProjectSlug() {
        route("/mods/search", "{\"data\":[]}");
        IOException failure = assertThrows(IOException.class, () -> catalog.files("mod", "unknown", "1.20.1"));
        assertTrue(failure.getMessage().contains("No CurseForge mod with slug: unknown"));
    }

    @Test
    void rejectsInvalidFileChecksum() {
        assertThrows(IllegalArgumentException.class,
                () -> new CurseForgeFile(5, 1, "mod.jar", "release", List.of(), true, false,
                        null, "zzzz", null, 1L));
        assertDoesNotThrow(() -> new CurseForgeFile(5, 1, "mod.jar", "release", List.of(), true, false,
                null, null, null, 1L));
    }

    @Test
    void contentDirectoryMapsEveryClass() {
        assertEquals("mods", CurseForgeCatalog.contentDirectory("mod"));
        assertEquals("modpacks", CurseForgeCatalog.contentDirectory("modpack"));
        assertEquals("resourcepacks", CurseForgeCatalog.contentDirectory("resourcepack"));
        assertEquals("shaderpacks", CurseForgeCatalog.contentDirectory("shader"));
        assertEquals("worlds", CurseForgeCatalog.contentDirectory("world"));
        assertEquals("datapacks", CurseForgeCatalog.contentDirectory("datapack"));
    }

    @Test
    void sendsNoApiKeyOnFileDownload() throws Exception {
        byte[] data = "sodium-bytes".getBytes(UTF_8);
        var downloadKey = new AtomicReference<String>();
        server.createContext("/files/sodium.jar", exchange -> {
            try (exchange) {
                downloadKey.set(exchange.getRequestHeaders().getFirst("x-api-key"));
                exchange.sendResponseHeaders(200, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        CurseForgeFile file = new CurseForgeFile(5, 1, "sodium.jar", "release", List.of(),
                true, false, api.resolve("files/sodium.jar").toString(), sha1(data), null, (long) data.length);

        catalog.install("mod", List.of(file), cache.resolve("game"), p -> {
        });
        assertNull(downloadKey.get());
    }

    @Test
    void mapsReleaseTypeIntegersToStrings() throws Exception {
        routeProject("sodium", 238222, 6, """
                {"data":[
                  {"id":5,"modId":238222,"fileName":"sodium.jar","releaseType":1,
                   "gameVersions":["1.20.1"],"isAvailable":true,"isServerPack":false,
                   "hashes":[{"algo":1,"value":"%s"}],"fileLength":1,"downloadUrl":null},
                  {"id":6,"modId":238222,"fileName":"sodium-beta.jar","releaseType":2,
                   "gameVersions":["1.20.1"],"isAvailable":true,"isServerPack":false,
                   "hashes":[{"algo":1,"value":"%s"}],"fileLength":1,"downloadUrl":null},
                  {"id":7,"modId":238222,"fileName":"sodium-alpha.jar","releaseType":3,
                   "gameVersions":["1.20.1"],"isAvailable":true,"isServerPack":false,
                   "hashes":[{"algo":1,"value":"%s"}],"fileLength":1,"downloadUrl":null}
                ]}
                """.formatted("0".repeat(40), "0".repeat(40), "0".repeat(40)));

        var types = catalog.files("mod", "sodium", "1.20.1").stream()
                .map(CurseForgeFile::fileName)
                .toList();
        assertEquals(List.of("sodium.jar", "sodium-beta.jar", "sodium-alpha.jar"), types);
        var releaseTypes = catalog.files("mod", "sodium", "1.20.1").stream()
                .map(CurseForgeFile::releaseType)
                .toList();
        assertEquals(List.of("release", "beta", "alpha"), releaseTypes);
    }

    @Test
    void installsFileWithMd5WhenSha1IsMissing() throws Exception {
        byte[] data = "md5-only".getBytes(UTF_8);
        String md5 = HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(data));
        file("/files/md5.jar", data);
        routeProject("sodium", 238222, 6, """
                {"data":[{"id":5,"modId":238222,"fileName":"md5.jar","releaseType":1,
                  "gameVersions":["1.20.1"],"isAvailable":true,"isServerPack":false,
                  "hashes":[{"algo":2,"value":"%s"}],
                  "fileLength":%d,"downloadUrl":"%s"}]}
                """.formatted(md5, data.length, api.resolve("files/md5.jar")));

        List<CurseForgeFile> files = catalog.files("mod", "sodium", "1.20.1");
        assertNull(files.get(0).sha1());
        assertEquals(md5, files.get(0).md5());
        List<Path> installed = catalog.install("mod", files, cache.resolve("game"), p -> {
        });
        assertArrayEquals(data, Files.readAllBytes(installed.get(0)));

        // A corrupted file that matches neither checksum is re-downloaded.
        Path target = installed.get(0);
        Files.write(target, "corrupted".getBytes(UTF_8));
        catalog.install("mod", files, cache.resolve("game"), p -> {
        });
        assertArrayEquals(data, Files.readAllBytes(target));
    }

    @Test
    void fetchesProjectsAcrossPages() throws Exception {
        var page = new java.util.concurrent.atomic.AtomicInteger();
        server.createContext("/mods/search", exchange -> {
            try (exchange) {
                int index = page.incrementAndGet();
                byte[] body = (index == 1
                        ? """
                        {"data":[{"id":1,"name":"One","slug":"one","gameId":432,"classId":6}],
                         "pagination":{"index":1,"pageSize":1,"resultCount":1,"totalCount":2}}
                        """
                        : """
                        {"data":[{"id":2,"name":"Two","slug":"two","gameId":432,"classId":6}],
                         "pagination":{"index":2,"pageSize":1,"resultCount":1,"totalCount":2}}
                        """).getBytes(UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });

        List<CurseForgeProject> projects = catalog.projects("mod");
        assertEquals(2, projects.size());
        assertEquals(List.of("one", "two"), projects.stream().map(CurseForgeProject::slug).toList());
    }

    @Test
    void rejectsProjectSlugOfAnotherClass() throws Exception {
        server.createContext("/mods/search", exchange -> {
            try (exchange) {
                byte[] body = """
                        {"data":[{"id":1,"name":"Shared","slug":"shared","gameId":432,"classId":6}]}
                        """.getBytes(UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });

        IOException failure = assertThrows(IOException.class,
                () -> catalog.files("resourcepack", "shared", "1.20.1"));
        assertTrue(failure.getMessage().contains("CurseForge slug shared is not a resourcepack"));
    }

    @Test
    void requireDownloadHostAcceptsCurseForgeHosts() throws Exception {
        ModrinthCatalog.requireDownloadHost("https://media.forgecdn.net/files/sodium.jar",
                CurseForgeCatalog.DOWNLOAD_HOSTS);
        ModrinthCatalog.requireDownloadHost("https://EDGE.FORGECDN.NET/files/sodium.jar",
                CurseForgeCatalog.DOWNLOAD_HOSTS);
        assertThrows(IOException.class, () -> ModrinthCatalog.requireDownloadHost(
                "https://evil.example.com/sodium.jar", CurseForgeCatalog.DOWNLOAD_HOSTS));
    }
}
