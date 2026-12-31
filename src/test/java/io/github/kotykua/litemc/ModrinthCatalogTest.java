package io.github.kotykua.litemc;

import com.google.gson.Gson;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class ModrinthCatalogTest {
    @TempDir
    Path cache;

    private HttpServer server;
    private URI api;
    private ModrinthCatalog catalog;

    private static String sha1(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(data));
    }

    private static String json(Object value) {
        return new Gson().toJson(value);
    }

    private static String sha512(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(data));
    }

    private static byte[] mrpackZip(String indexJson, Map<String, byte[]> files) throws IOException {
        var out = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(out)) {
            if (indexJson != null) {
                zip.putNextEntry(new ZipEntry("modrinth.index.json"));
                zip.write(indexJson.getBytes(UTF_8));
                zip.closeEntry();
            }
            for (var entry : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        api = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        var store = new ArtifactStore(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build());
        catalog = new ModrinthCatalog(store, api);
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

    private String versionJson(String filename, String url, String sha1, int size) {
        return """
                [{"id":"Q5eO2uNw","version_number":"mc1.20.1-0.5.13-fabric","version_type":"release",
                  "game_versions":["1.20.1"],"loaders":["fabric"],
                  "files":[{"filename":"%s","url":"%s","hashes":{"sha1":"%s"},"size":%d,"primary":true}]}]
                """.formatted(filename, url, sha1, size);
    }

    @Test
    void listsProjectsOfRequestedCategory() throws Exception {
        route("/search", "{\"hits\":[{\"project_id\":\"AANobbMI\",\"project_type\":\"mod\",\"slug\":\"sodium\",\"title\":\"Sodium\"}]}");
        var projects = catalog.projects("mod");
        assertEquals(1, projects.size());
        assertEquals(new ModrinthProject("AANobbMI", "sodium", "Sodium", "mod"), projects.get(0));
    }

    @Test
    void requestFiltersByProjectType() throws Exception {
        var query = new AtomicReference<String>();
        server.createContext("/search", exchange -> {
            try (exchange) {
                query.set(exchange.getRequestURI().getQuery());
                byte[] body = "{\"hits\":[]}".getBytes(UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });

        catalog.projects("shader");
        assertNotNull(query.get());
        assertTrue(query.get().contains("project_type:shader"));
        assertFalse(query.get().contains("q="), query.get());
    }

    @Test
    void requestIncludesSearchQuery() throws Exception {
        var query = new AtomicReference<String>();
        server.createContext("/search", exchange -> {
            try (exchange) {
                query.set(exchange.getRequestURI().getQuery());
                byte[] body = "{\"hits\":[]}".getBytes(UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });

        catalog.projects("mod", "sodium");
        assertNotNull(query.get());
        assertTrue(query.get().contains("q=sodium"), query.get());
        assertTrue(query.get().contains("project_type:mod"), query.get());

        catalog.projects("mod", "   ");
        assertFalse(query.get().contains("q="), query.get());
    }

    @Test
    void rejectsUnknownCategory() {
        assertThrows(IllegalArgumentException.class, () -> catalog.projects("world"));
        assertThrows(IllegalArgumentException.class, () -> catalog.projects(null));
    }

    @Test
    void listsVersionsForExactMinecraftVersion() throws Exception {
        byte[] mod = "sodium-mod-bytes".getBytes(UTF_8);
        route("/project/sodium/version",
                versionJson("sodium-fabric-0.5.13+mc1.20.1.jar",
                        api.resolve("files/sodium.jar").toString(), sha1(mod), mod.length));
        route("/project/other/version",
                "[{\"id\":\"BAD\",\"version_number\":\"mc1.20.2-0.5.13\",\"version_type\":\"beta\","
                        + "\"game_versions\":[\"1.20.2\"],\"loaders\":[],\"files\":[]}]");

        List<ModrinthVersion> versions = catalog.versions("sodium", "1.20.1");
        assertEquals(1, versions.size());
        ModrinthVersion version = versions.get(0);
        assertEquals("Q5eO2uNw", version.id());
        assertEquals("mc1.20.1-0.5.13-fabric", version.versionNumber());
        assertEquals("release", version.versionType());
        assertEquals(List.of("1.20.1"), version.gameVersions());
        assertEquals(List.of("fabric"), version.loaders());
        assertEquals(1, version.files().size());
        ModrinthFile file = version.files().get(0);
        assertEquals("sodium-fabric-0.5.13+mc1.20.1.jar", file.filename());
        assertTrue(file.primary());
        assertEquals(sha1(mod), file.sha1());
        assertEquals(mod.length, file.size());

        assertTrue(catalog.versions("sodium", "1.20.2").isEmpty());
        assertTrue(catalog.versions("other", "1.20.1").isEmpty());
    }

    @Test
    void rejectsInvalidProjectAndVersionEntries() throws Exception {
        route("/project/sodium/version", "[{}]");
        IOException failure = assertThrows(IOException.class, () -> catalog.versions("sodium", "1.20.1"));
        assertTrue(failure.getMessage().contains("Invalid Modrinth version entry"));

        route("/search", "{\"hits\":[{\"slug\":\"sodium\"}]}");
        failure = assertThrows(IOException.class, () -> catalog.projects("mod"));
        assertTrue(failure.getMessage().contains("Invalid Modrinth project entry"));
    }

    @Test
    void downloadsFilesIntoGameDirectoryByCategory() throws Exception {
        byte[] mod = "sodium-mod-bytes".getBytes(UTF_8);
        file("/files/sodium.jar", mod);
        route("/project/sodium/version",
                versionJson("sodium-fabric-0.5.13+mc1.20.1.jar",
                        api.resolve("files/sodium.jar").toString(), sha1(mod), mod.length));

        var progress = new ArrayList<InstallProgress>();
        ModrinthVersion version = catalog.versions("sodium", "1.20.1").get(0);
        List<Path> installed = catalog.install("mod", version, cache.resolve("game"), progress::add);
        assertEquals(1, installed.size());
        assertEquals(cache.resolve("game/mods/sodium-fabric-0.5.13+mc1.20.1.jar"), installed.get(0));
        assertArrayEquals(mod, Files.readAllBytes(installed.get(0)));
        assertEquals(1, progress.size());
        InstallProgress last = progress.get(progress.size() - 1);
        assertEquals(1, last.completed());
        assertEquals(1, last.total());
        assertEquals(installed.get(0), last.file());
        assertTrue(last.downloaded());

        // Idempotent: existing file matching the checksum is reused.
        installed = catalog.install("mod", version, cache.resolve("game"), progress::add);
        assertEquals(1, installed.size());
        assertFalse(progress.get(progress.size() - 1).downloaded());
    }

    @Test
    void reDownloadRepairsCorruptedFile() throws Exception {
        byte[] mod = "sodium-mod-bytes".getBytes(UTF_8);
        file("/files/sodium.jar", mod);
        route("/project/sodium/version",
                versionJson("sodium-fabric-0.5.13+mc1.20.1.jar",
                        api.resolve("files/sodium.jar").toString(), sha1(mod), mod.length));

        Path target = cache.resolve("game/mods/sodium-fabric-0.5.13+mc1.20.1.jar");
        Files.createDirectories(target.getParent());
        Files.write(target, "corrupted".getBytes(UTF_8));

        List<Path> installed = catalog.install("mod",
                catalog.versions("sodium", "1.20.1").get(0), cache.resolve("game"), progress -> {
                });
        assertArrayEquals(mod, Files.readAllBytes(target));
    }

    @Test
    void rejectsTraversingFileName() throws Exception {
        byte[] mod = "sodium-mod-bytes".getBytes(UTF_8);
        route("/project/sodium/version",
                versionJson("../evil.jar", api.resolve("files/sodium.jar").toString(), sha1(mod), mod.length));

        var version = catalog.versions("sodium", "1.20.1").get(0);
        IOException failure = assertThrows(IOException.class, () ->
                catalog.install("mod", version, cache.resolve("game"), progress -> {
                }));
        assertEquals("Invalid Minecraft file path: ../evil.jar", failure.getMessage());
    }

    @Test
    void rejectsInvalidSha1Checksum() {
        assertThrows(IllegalArgumentException.class,
                () -> new ModrinthFile("mod.jar", "https://example.com/mod.jar", "zzzz", null, 1L, true));
        assertThrows(IllegalArgumentException.class,
                () -> new ModrinthFile("mod.jar", "https://example.com/mod.jar", "00", null, 1L, true));
        assertDoesNotThrow(() -> new ModrinthFile("mod.jar", "https://example.com/mod.jar", null, null, 1L, true));
    }

    @Test
    void contentDirectoryMapsEveryCategory() {
        assertEquals("mods", ModrinthCatalog.contentDirectory("mod"));
        assertEquals("resourcepacks", ModrinthCatalog.contentDirectory("resourcepack"));
        assertEquals("datapacks", ModrinthCatalog.contentDirectory("datapack"));
        assertEquals("shaderpacks", ModrinthCatalog.contentDirectory("shader"));
        assertEquals("modpacks", ModrinthCatalog.contentDirectory("modpack"));
    }

    @Test
    void projectsRejectsMissingHits() throws Exception {
        route("/search", "{\"hits\":null}");
        IOException failure = assertThrows(IOException.class, () -> catalog.projects("mod"));
        assertTrue(failure.getMessage().contains("Modrinth search returned no projects"));
    }

    @Test
    void versionsRejectsInvalidFileEntry() throws Exception {
        route("/project/broken/version", "[{\"id\":\"x\",\"version_number\":\"1\",\"version_type\":\"release\","
                + "\"game_versions\":[\"1.20.1\"],\"loaders\":[],"
                + "\"files\":[{\"url\":\"https://example.com/f.jar\"}]}]");
        IOException failure = assertThrows(IOException.class, () -> catalog.versions("broken", "1.20.1"));
        assertTrue(failure.getMessage().contains("Invalid Modrinth file entry"));
    }

    @Test
    void installWithoutFilesReturnsEmptyList() throws Exception {
        ModrinthVersion empty = new ModrinthVersion("id", "1.0", "release",
                List.of("1.20.1"), List.of(), List.of());
        List<Path> installed = catalog.install("mod", empty, cache.resolve("game"), progress -> {
        });
        assertEquals(List.of(), installed);
    }

    @Test
    void installsFileWithoutChecksum() throws Exception {
        byte[] mod = "no-checksum-mod".getBytes(UTF_8);
        file("/files/nosum.jar", mod);
        route("/project/nosum/version", "[{\"id\":\"n\",\"version_number\":\"1\",\"version_type\":\"release\","
                + "\"game_versions\":[\"1.20.1\"],\"loaders\":[],"
                + "\"files\":[{\"filename\":\"nosum.jar\",\"url\":\"" + api.resolve("files/nosum.jar")
                + "\",\"size\":" + mod.length + ",\"primary\":true}]}]");

        ModrinthVersion version = catalog.versions("nosum", "1.20.1").get(0);
        assertNull(version.files().get(0).sha1());
        List<Path> installed = catalog.install("mod", version, cache.resolve("game"), progress -> {
        });
        assertEquals(1, installed.size());
        assertArrayEquals(mod, Files.readAllBytes(installed.get(0)));
    }

    @Test
    void resourcepackDatapackShaderAndModpackUseTheirOwnDirectory() throws Exception {
        byte[] pack = "pack-bytes".getBytes(UTF_8);
        String shaderJson = versionJson("bsl-shaders.zip",
                api.resolve("files/bsl-shaders.zip").toString(), sha1(pack), pack.length);
        file("/files/bsl-shaders.zip", pack);
        route("/project/bsl-shaders/version", shaderJson);

        ModrinthVersion version = catalog.versions("bsl-shaders", "1.20.1").get(0);
        List<Path> installed = catalog.install("shader", version, cache.resolve("game"), progress -> {
        });
        assertEquals(cache.resolve("game/shaderpacks/bsl-shaders.zip"), installed.get(0));
        assertArrayEquals(pack, Files.readAllBytes(installed.get(0)));

        String datapackJson = versionJson("terralith.zip",
                api.resolve("files/terralith.zip").toString(), sha1(pack), pack.length);
        file("/files/terralith.zip", pack);
        route("/project/terralith/version", datapackJson);
        ModrinthVersion datapack = catalog.versions("terralith", "1.20.1").get(0);
        installed = catalog.install("datapack", datapack, cache.resolve("game"), progress -> {
        });
        assertEquals(cache.resolve("game/datapacks/terralith.zip"), installed.get(0));
        assertArrayEquals(pack, Files.readAllBytes(installed.get(0)));
    }

    @Test
    void installMrpackDownloadsFilesAndAppliesOverrides() throws Exception {
        byte[] mod = "sodium".getBytes(UTF_8);
        byte[] override = "override".getBytes(UTF_8);
        file("/files/sodium.jar", mod);
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(
                        Map.of(
                                "path", "mods/sodium.jar",
                                "hashes", Map.of("sha1", sha1(mod), "sha512", sha512(mod)),
                                "env", Map.of("client", "required", "server", "unsupported"),
                                "downloads", List.of(api.resolve("files/sodium.jar").toString()),
                                "fileSize", (long) mod.length),
                        Map.of(
                                "path", "server/only.txt",
                                "env", Map.of("client", "unsupported", "server", "required"),
                                "hashes", Map.of("sha1", "da39a3ee5e6b4b0d3255bfef95601890afd80709",
                                        "sha512", "cf83e1357eefb8bdf1542850d66d8007d620e4050b5715dc83f4a921d36ce9ce47d0d13c5d85f2b0ff8318d2877eec2f63b931bd47417a81a538327af927da3e"),
                                "fileSize", 0L)),
                "dependencies", Map.of("minecraft", "1.20.1"));
        byte[] pack = mrpackZip(json(index), Map.of("overrides/structure.txt", override));
        Path packFile = cache.resolve("pack.mrpack");
        Files.write(packFile, pack);

        var progress = new ArrayList<InstallProgress>();
        List<Path> installed = catalog.installMrpack(packFile, cache.resolve("game"), progress::add);
        assertEquals(2, installed.size());
        assertEquals(cache.resolve("game/mods/sodium.jar"), installed.get(0));
        assertArrayEquals(mod, Files.readAllBytes(installed.get(0)));
        assertEquals(cache.resolve("game/structure.txt"), installed.get(1));
        assertArrayEquals(override, Files.readAllBytes(installed.get(1)));
        assertEquals(2, progress.size());
        assertTrue(progress.get(0).downloaded());
        assertFalse(progress.get(1).downloaded());
        assertEquals(2, progress.get(1).total());
    }

    @Test
    void installMrpackRejectsMissingSha1() throws Exception {
        byte[] mod = "sodium".getBytes(UTF_8);
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(Map.of(
                        "path", "mods/sodium.jar",
                        "hashes", Map.of("sha512", sha512(mod)),
                        "downloads", List.of(api.resolve("files/sodium.jar").toString()),
                        "fileSize", (long) mod.length)),
                "dependencies", Map.of("minecraft", "1.20.1"));
        byte[] pack = mrpackZip(json(index), Map.of());
        Path packFile = cache.resolve("pack.mrpack");
        Files.write(packFile, pack);

        IOException failure = assertThrows(IOException.class,
                () -> catalog.installMrpack(packFile, cache.resolve("game"), progress -> {
                }));
        assertEquals("Modpack file entry is missing its hashes: mods/sodium.jar", failure.getMessage());
    }

    @Test
    void installMrpackRejectsSha512Mismatch() throws Exception {
        byte[] mod = "sodium".getBytes(UTF_8);
        file("/files/sodium.jar", mod);
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(Map.of(
                        "path", "mods/sodium.jar",
                        "hashes", Map.of("sha1", sha1(mod), "sha512", "0".repeat(128)),
                        "downloads", List.of(api.resolve("files/sodium.jar").toString()),
                        "fileSize", (long) mod.length)),
                "dependencies", Map.of("minecraft", "1.20.1"));
        byte[] pack = mrpackZip(json(index), Map.of());
        Path packFile = cache.resolve("pack.mrpack");
        Files.write(packFile, pack);

        IOException failure = assertThrows(IOException.class,
                () -> catalog.installMrpack(packFile, cache.resolve("game"), progress -> {
                }));
        assertTrue(failure.getMessage().contains("Could not download"));
        assertTrue(failure.getCause().getMessage().contains("SHA-512 mismatch"));
        assertFalse(Files.exists(cache.resolve("game/mods/sodium.jar")));
    }

    @Test
    void installMrpackRejectsSha1Mismatch() throws Exception {
        byte[] mod = "sodium".getBytes(UTF_8);
        byte[] served = "wrong".getBytes(UTF_8);
        file("/files/sodium.jar", served);
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(Map.of(
                        "path", "mods/sodium.jar",
                        "hashes", Map.of("sha1", sha1(mod), "sha512", sha512(served)),
                        "downloads", List.of(api.resolve("files/sodium.jar").toString()),
                        "fileSize", (long) served.length)),
                "dependencies", Map.of("minecraft", "1.20.1"));
        byte[] pack = mrpackZip(json(index), Map.of());
        Path packFile = cache.resolve("pack.mrpack");
        Files.write(packFile, pack);

        IOException failure = assertThrows(IOException.class,
                () -> catalog.installMrpack(packFile, cache.resolve("game"), progress -> {
                }));
        assertTrue(failure.getMessage().contains("Could not download"));
    }

    @Test
    void installMrpackRejectsTraversingFilePath() throws Exception {
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(Map.of(
                        "path", "../evil.txt",
                        "hashes", Map.of("sha1", "0".repeat(40), "sha512", "0".repeat(128)),
                        "downloads", List.of(api.resolve("files/sodium.jar").toString()))),
                "dependencies", Map.of("minecraft", "1.20.1"));
        byte[] pack = mrpackZip(json(index), Map.of());
        Path packFile = cache.resolve("pack.mrpack");
        Files.write(packFile, pack);

        IOException failure = assertThrows(IOException.class,
                () -> catalog.installMrpack(packFile, cache.resolve("game"), progress -> {
                }));
        assertEquals("Invalid Minecraft file path: ../evil.txt", failure.getMessage());
    }

    @Test
    void installMrpackRejectsMissingIndex() throws Exception {
        byte[] pack = mrpackZip(null, Map.of());
        Path packFile = cache.resolve("pack.mrpack");
        Files.write(packFile, pack);

        IOException failure = assertThrows(IOException.class,
                () -> catalog.installMrpack(packFile, cache.resolve("game"), progress -> {
                }));
        assertTrue(failure.getMessage().contains("missing modrinth.index.json"));
    }

    @Test
    void installMrpackRejectsUnsupportedFormatVersion() throws Exception {
        var index = Map.of(
                "formatVersion", 2,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(),
                "dependencies", Map.of());
        byte[] pack = mrpackZip(json(index), Map.of());
        Path packFile = cache.resolve("pack.mrpack");
        Files.write(packFile, pack);

        IOException failure = assertThrows(IOException.class,
                () -> catalog.installMrpack(packFile, cache.resolve("game"), progress -> {
                }));
        assertTrue(failure.getMessage().contains("Unsupported modpack format version: 2"));
    }

    @Test
    void installMrpackIgnoresUnknownDependency() throws Exception {
        byte[] mod = "sodium".getBytes(UTF_8);
        file("/files/sodium.jar", mod);
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(Map.of(
                        "path", "mods/sodium.jar",
                        "hashes", Map.of("sha1", sha1(mod), "sha512", sha512(mod)),
                        "downloads", List.of(api.resolve("files/sodium.jar").toString()),
                        "fileSize", (long) mod.length)),
                "dependencies", Map.of("minecraft", "1.20.1", "optifine", "1.0"));
        byte[] pack = mrpackZip(json(index), Map.of());
        Path packFile = cache.resolve("pack.mrpack");
        Files.write(packFile, pack);

        List<Path> installed = catalog.installMrpack(packFile, cache.resolve("game"), progress -> {
        });
        assertEquals(1, installed.size());
        assertArrayEquals(mod, Files.readAllBytes(cache.resolve("game/mods/sodium.jar")));
    }

    @Test
    void installMrpackRejectsNonMinecraftGame() throws Exception {
        var index = Map.of(
                "formatVersion", 1,
                "game", "java",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(),
                "dependencies", Map.of());
        byte[] pack = mrpackZip(json(index), Map.of());
        Path packFile = cache.resolve("pack.mrpack");
        Files.write(packFile, pack);

        IOException failure = assertThrows(IOException.class,
                () -> catalog.installMrpack(packFile, cache.resolve("game"), progress -> {
                }));
        assertEquals("Unsupported modpack game: java", failure.getMessage());
    }

    @Test
    void installMrpackRejectsDownloadFromUnknownHost() throws Exception {
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(Map.of(
                        "path", "mods/sodium.jar",
                        "hashes", Map.of("sha1", "0".repeat(40), "sha512", "0".repeat(128)),
                        "fileSize", 0L,
                        "downloads", List.of("https://evil.example.com/sodium.jar"))),
                "dependencies", Map.of("minecraft", "1.20.1"));
        byte[] pack = mrpackZip(json(index), Map.of());
        Path packFile = cache.resolve("pack.mrpack");
        Files.write(packFile, pack);

        IOException failure = assertThrows(IOException.class,
                () -> catalog.installMrpack(packFile, cache.resolve("game"), progress -> {
                }));
        assertTrue(failure.getMessage().contains("Download host is not allowed"));
    }

    @Test
    void requireDownloadHostAcceptsKnownHostsCaseInsensitively() {
        assertDoesNotThrow(() -> ModrinthCatalog.requireDownloadHost("https://cdn.modrinth.com/files/sodium.jar"));
        assertDoesNotThrow(() -> ModrinthCatalog.requireDownloadHost("https://CDN.MODRINTH.COM/files/sodium.jar"));
        assertDoesNotThrow(() -> ModrinthCatalog.requireDownloadHost("https://github.com/owner/repo/releases/download/1.0/mod.jar"));
        assertDoesNotThrow(() -> ModrinthCatalog.requireDownloadHost("http://127.0.0.1:8080/files/sodium.jar"));
        assertDoesNotThrow(() -> ModrinthCatalog.requireDownloadHost("http://localhost:8080/files/sodium.jar"));
        assertDoesNotThrow(() -> ModrinthCatalog.requireDownloadHost("http://127.0.0.2:8080/files/sodium.jar"));
    }

    @Test
    void requireDownloadHostRejectsLoopholes() {
        assertThrows(IOException.class,
                () -> ModrinthCatalog.requireDownloadHost("http://cdn.modrinth.com/files/sodium.jar"));
        assertThrows(IOException.class,
                () -> ModrinthCatalog.requireDownloadHost("http://127.evil.com/files/sodium.jar"));
        assertThrows(IOException.class,
                () -> ModrinthCatalog.requireDownloadHost("https://127.evil.com/files/sodium.jar"));
        assertThrows(IOException.class,
                () -> ModrinthCatalog.requireDownloadHost("https://evil.example.com/sodium.jar"));
        assertThrows(IOException.class,
                () -> ModrinthCatalog.requireDownloadHost("ftp://cdn.modrinth.com/files/sodium.jar"));
    }

    @Test
    void installMrpackFallsBackToMirrorWhenFirstDownloadFails() throws Exception {
        byte[] mod = "sodium".getBytes(UTF_8);
        file("/files/sodium.jar", mod);
        server.createContext("/dead", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(404, -1);
            }
        });
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(Map.of(
                        "path", "mods/sodium.jar",
                        "hashes", Map.of("sha1", sha1(mod), "sha512", sha512(mod)),
                        "downloads", List.of(
                                api.resolve("dead/sodium.jar").toString(),
                                api.resolve("files/sodium.jar").toString()),
                        "fileSize", (long) mod.length)),
                "dependencies", Map.of("minecraft", "1.20.1"));
        byte[] pack = mrpackZip(json(index), Map.of());
        Path packFile = cache.resolve("pack.mrpack");
        Files.write(packFile, pack);

        List<Path> installed = catalog.installMrpack(packFile, cache.resolve("game"), progress -> {
        });
        assertEquals(1, installed.size());
        assertArrayEquals(mod, Files.readAllBytes(cache.resolve("game/mods/sodium.jar")));
    }

    @Test
    void installMrpackRejectsDuplicateFilePath() throws Exception {
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(Map.of(
                                "path", "mods/sodium.jar",
                                "hashes", Map.of("sha1", "0".repeat(40), "sha512", "0".repeat(128)),
                                "fileSize", 0L,
                                "downloads", List.of(api.resolve("files/sodium.jar").toString())),
                        Map.of(
                                "path", "mods/sodium.jar",
                                "hashes", Map.of("sha1", "0".repeat(40), "sha512", "0".repeat(128)),
                                "fileSize", 0L,
                                "downloads", List.of(api.resolve("files/sodium.jar").toString()))),
                "dependencies", Map.of("minecraft", "1.20.1"));
        byte[] pack = mrpackZip(json(index), Map.of());
        Path packFile = cache.resolve("pack.mrpack");
        Files.write(packFile, pack);

        IOException failure = assertThrows(IOException.class,
                () -> catalog.installMrpack(packFile, cache.resolve("game"), progress -> {
                }));
        assertEquals("Duplicate modpack file path: mods/sodium.jar", failure.getMessage());
    }

    @Test
    void installMrpackRejectsMissingMinecraftDependency() throws Exception {
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(),
                "dependencies", Map.of());
        byte[] pack = mrpackZip(json(index), Map.of());
        Path packFile = cache.resolve("pack.mrpack");
        Files.write(packFile, pack);

        IOException failure = assertThrows(IOException.class,
                () -> catalog.installMrpack(packFile, cache.resolve("game"), progress -> {
                }));
        assertEquals("Modpack index is missing its minecraft dependency", failure.getMessage());
    }

    @Test
    void installMrpackRejectsOverrideTraversal() throws Exception {
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(),
                "dependencies", Map.of("minecraft", "1.20.1"));
        byte[] pack = mrpackZip(json(index), Map.of(
                "overrides/../evil.txt", "evil".getBytes(UTF_8)));
        Path packFile = cache.resolve("pack.mrpack");
        Files.write(packFile, pack);

        IOException failure = assertThrows(IOException.class,
                () -> catalog.installMrpack(packFile, cache.resolve("game"), progress -> {
                }));
        assertTrue(failure.getMessage().contains("Invalid Minecraft file path: .."));
    }

    @Test
    void installMrpackSkipsOptionalFiles() throws Exception {
        byte[] mod = "sodium".getBytes(UTF_8);
        byte[] optional = "optional".getBytes(UTF_8);
        file("/files/sodium.jar", mod);
        file("/files/optional.txt", optional);
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(Map.of(
                                "path", "mods/sodium.jar",
                                "hashes", Map.of("sha1", sha1(mod), "sha512", sha512(mod)),
                                "downloads", List.of(api.resolve("files/sodium.jar").toString()),
                                "fileSize", (long) mod.length),
                        Map.of(
                                "path", "optional.txt",
                                "hashes", Map.of("sha1", sha1(optional), "sha512", sha512(optional)),
                                "env", Map.of("client", "optional"),
                                "downloads", List.of(api.resolve("files/optional.txt").toString()),
                                "fileSize", (long) optional.length)),
                "dependencies", Map.of("minecraft", "1.20.1"));
        byte[] pack = mrpackZip(json(index), Map.of());
        Path packFile = cache.resolve("pack.mrpack");
        Files.write(packFile, pack);

        List<Path> installed = catalog.installMrpack(packFile, cache.resolve("game"), progress -> {
        }, false);
        assertEquals(1, installed.size());
        assertFalse(Files.exists(cache.resolve("game/optional.txt")));
    }

    @Test
    void installMrpackReplacesSymlinkedOverride() throws Exception {
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(),
                "dependencies", Map.of("minecraft", "1.20.1"));
        byte[] override = "override".getBytes(UTF_8);
        byte[] pack = mrpackZip(json(index), Map.of("overrides/conf.txt", override));
        Path packFile = cache.resolve("pack.mrpack");
        Files.write(packFile, pack);
        Path game = cache.resolve("game");
        Files.createDirectories(game);
        Path outside = cache.resolve("outside.txt");
        Files.writeString(outside, "outside");
        Files.createSymbolicLink(game.resolve("conf.txt"), outside);

        List<Path> installed = catalog.installMrpack(packFile, game, progress -> {
        });
        assertEquals(1, installed.size());
        assertArrayEquals(override, Files.readAllBytes(game.resolve("conf.txt")));
        assertEquals("outside", Files.readString(outside));
    }

    @Test
    void installMrpackClientOverridesWin() throws Exception {
        byte[] override = "override".getBytes(UTF_8);
        byte[] clientOverride = "client-override".getBytes(UTF_8);
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(),
                "dependencies", Map.of("minecraft", "1.20.1"));
        byte[] pack = mrpackZip(json(index), Map.of(
                "overrides/conf.txt", override,
                "client-overrides/conf.txt", clientOverride));
        Path packFile = cache.resolve("pack.mrpack");
        Files.write(packFile, pack);

        List<Path> installed = catalog.installMrpack(packFile, cache.resolve("game"), progress -> {
        });
        assertEquals(1, installed.size());
        assertEquals(cache.resolve("game/conf.txt"), installed.get(0));
        assertArrayEquals(clientOverride, Files.readAllBytes(cache.resolve("game/conf.txt")));
    }

    @Test
    void installMrpackReusesExistingFilesWithoutRedownloading() throws Exception {
        byte[] mod = "sodium".getBytes(UTF_8);
        file("/files/sodium.jar", mod);
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(Map.of(
                        "path", "mods/sodium.jar",
                        "hashes", Map.of("sha1", sha1(mod), "sha512", sha512(mod)),
                        "downloads", List.of(api.resolve("files/sodium.jar").toString()),
                        "fileSize", (long) mod.length)),
                "dependencies", Map.of("minecraft", "1.20.1"));
        byte[] pack = mrpackZip(json(index), Map.of());
        Path packFile = cache.resolve("pack.mrpack");
        Files.write(packFile, pack);

        catalog.installMrpack(packFile, cache.resolve("game"), progress -> {
        });
        var progress = new ArrayList<InstallProgress>();
        List<Path> installed = catalog.installMrpack(packFile, cache.resolve("game"), progress::add);

        assertEquals(1, installed.size());
        assertFalse(progress.get(0).downloaded());
        assertArrayEquals(mod, Files.readAllBytes(installed.get(0)));
    }
}
