package io.github.kotykua.litemc;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.*;

class LauncherAdvancedTest {
    @TempDir
    Path temp;

    private HttpServer server;
    private URI base;
    private final Map<String, byte[]> routes = new ConcurrentHashMap<>();
    private final Map<String, Integer> statuses = new ConcurrentHashMap<>();

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    private void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        server.createContext("/", exchange -> {
            try (exchange) {
                String path = exchange.getRequestURI().getPath();
                Integer status = statuses.get(path);
                byte[] body = routes.get(path);
                if (status != null) {
                    exchange.sendResponseHeaders(status, -1);
                } else if (body == null) {
                    exchange.sendResponseHeaders(404, -1);
                } else {
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
            }
        });
        server.start();
    }

    private static String sha1(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes));
    }

    private Map<String, Object> file(String path, byte[] data) throws Exception {
        routes.put(path, data);
        return new LinkedHashMap<>(Map.of("url", base.resolve(path.substring(1)).toString(),
                "size", data.length, "sha1", sha1(data)));
    }

    /** Serves a minimal standalone vanilla version "test" with no assets. */
    private void serveVanilla() throws Exception {
        byte[] client = "client".getBytes(StandardCharsets.UTF_8);
        Map<String, Object> clientFile = file("/client", client);
        Map<String, Object> library = file("/lib.jar", "lib".getBytes(StandardCharsets.UTF_8));
        library.put("path", "fixture/linux/1/linux-1.jar");
        Map<String, Object> index = file("/index", "{\"objects\":{}}".getBytes(StandardCharsets.UTF_8));
        index.put("id", "idx");
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("id", "test");
        details.put("type", "release");
        details.put("mainClass", "fixture.Main");
        details.put("javaVersion", Map.of("majorVersion", 17));
        details.put("downloads", Map.of("client", clientFile));
        details.put("assetIndex", index);
        details.put("libraries", List.of(Map.of("name", "fixture:linux:1",
                "downloads", Map.of("artifact", library))));
        Map<String, Object> version = file("/test-version.json", json(details));
        version.put("id", "test");
        version.put("type", "release");
        setManifest(List.of(version));
    }

    private void setManifest(List<Map<String, Object>> versions) {
        String latest = String.valueOf(versions.get(0).get("id"));
        routes.put("/manifest", json(Map.of(
                "latest", Map.of("release", latest, "snapshot", latest),
                "versions", versions)));
    }

    private Map<Loader, URI> endpoints() {
        Map<Loader, URI> endpoints = new EnumMap<>(Loader.class);
        endpoints.put(Loader.FABRIC, base.resolve("fabric/"));
        endpoints.put(Loader.QUILT, base.resolve("quilt/"));
        endpoints.put(Loader.FORGE, base.resolve("forge/"));
        endpoints.put(Loader.NEOFORGE, base.resolve("neoforge/"));
        endpoints.put(Loader.LITELOADER, base.resolve("liteloader/"));
        return endpoints;
    }

    private MinecraftLauncher launcher(Path cache) {
        return new MinecraftLauncher(cache, base.resolve("manifest"), base.resolve("objects/"),
                new Platform("linux", "6.12", "amd64"), endpoints(), base.resolve("optifine/"));
    }

    private static byte[] json(Object value) {
        return new com.google.gson.Gson().toJson(value).getBytes(StandardCharsets.UTF_8);
    }

    private static Map<String, Object> versionEntry(String id, String url, byte[] body) throws Exception {
        return new LinkedHashMap<>(Map.of("id", id, "type", "release",
                "url", url, "sha1", sha1(body)));
    }

    @Test
    void catalogFallbackWithoutLocalCopyFailsAndUnknownVersionIsRejected() throws Exception {
        startServer();
        statuses.put("/manifest", 500);
        MinecraftLauncher offline = launcher(temp.resolve("cache"));
        IOException failure = assertThrows(IOException.class, offline::versions);
        assertTrue(failure.getSuppressed().length > 0, "missing cached catalog should be attached as suppressed");

        statuses.remove("/manifest");
        serveVanilla();
        assertEquals("test", offline.versions().latestRelease());
        assertThrows(IllegalArgumentException.class, () -> offline.versionInfo("missing"));
    }

    @Test
    void versionMetadataMustMatchRequestedIdAndBeStandalone() throws Exception {
        startServer();
        byte[] wrongId = json(Map.of("id", "other", "type", "release", "mainClass", "Main"));
        byte[] child = json(Map.of("id", "child", "type", "release", "mainClass", "Main", "inheritsFrom", "test"));
        routes.put("/wrong.json", wrongId);
        routes.put("/child.json", child);
        setManifest(List.of(
                versionEntry("wrong", base.resolve("wrong.json").toString(), wrongId),
                versionEntry("child", base.resolve("child.json").toString(), child)));
        MinecraftLauncher launcher = launcher(temp.resolve("cache"));

        IOException wrongFailure = assertThrows(IOException.class, () -> launcher.versionInfo("wrong"));
        assertTrue(wrongFailure.getMessage().contains("does not match"), wrongFailure.toString());
        IOException childFailure = assertThrows(IOException.class, () -> launcher.versionInfo("child"));
        assertTrue(childFailure.getMessage().contains("standalone"), childFailure.toString());
    }

    @Test
    void catalogRejectsDuplicateVersionIdsAndMissingLatestVersions() throws Exception {
        startServer();
        byte[] details = json(Map.of("id", "test", "type", "release", "mainClass", "Main"));
        routes.put("/v.json", details);
        String url = base.resolve("v.json").toString();
        setManifest(List.of(versionEntry("test", url, details), versionEntry("test", url, details)));
        assertTrue(assertThrows(IOException.class, () -> launcher(temp.resolve("c1")).versions())
                .getMessage().contains("Duplicate version ID"));

        byte[] other = json(Map.of("id", "other", "type", "release", "mainClass", "Main"));
        routes.put("/o.json", other);
        routes.put("/manifest", json(Map.of("latest", Map.of("release", "test", "snapshot", "test"),
                "versions", List.of(versionEntry("other", base.resolve("o.json").toString(), other)))));
        assertTrue(assertThrows(IOException.class, () -> launcher(temp.resolve("c2")).versions())
                .getMessage().contains("Latest versions are missing"));
    }

    @Test
    void forgeInstallerPathBuildsProfileAndRepairsClientJarLocation() throws Exception {
        startServer();
        serveVanilla();
        String source = """
                package fixtures;
                import java.nio.file.Files;
                import java.nio.file.Path;
                public final class DynamicForgeFixture {
                    public static void main(String[] args) throws Exception {
                        String id = "2.0";
                        Path profile = Path.of(args[1], "versions", id, id + ".json");
                        Files.createDirectories(profile.getParent());
                        Files.writeString(profile,
                                "{\\"id\\":\\"" + id + "\\",\\"type\\":\\"release\\",\\"mainClass\\":\\"fixture.Main\\","
                                + "\\"inheritsFrom\\":\\"test\\",\\"libraries\\":[]}");
                    }
                }
                """;
        byte[] installer = fixtureJar("fixtures.DynamicForgeFixture", source, "fixtures.DynamicForgeFixture",
                Map.of("install_profile.json", "{\"minecraft\":\"test\",\"version\":\"2.0\"}".getBytes(StandardCharsets.UTF_8)));
        String path = "/forge/net/minecraftforge/forge/test-2.0/forge-test-2.0-installer.jar";
        routes.put(path, installer);
        routes.put(path + ".sha1", sha1(installer).getBytes(StandardCharsets.UTF_8));

        Path cache = temp.resolve("cache");
        Path game = temp.resolve("game");
        Installation installed = launcher(cache).install(Loader.FORGE, "test", "2.0", game);

        assertEquals(new VersionInfo("2.0", "release", 17), installed.version());
        assertEquals(game.toAbsolutePath().normalize(), installed.gameDirectory());
        Path root = cache.resolve("loaders/forge/test/2.0");
        assertEquals("2.0", Files.readString(root.resolve(".installed")));
        assertTrue(Files.isRegularFile(root.resolve("versions/2.0/2.0.json")));
        // The client JAR is mirrored next to the generated profile rather than using the vanilla cache path.
        assertTrue(Files.isRegularFile(root.resolve("versions/2.0/2.0.jar")));
        assertTrue(Files.isRegularFile(root.resolve("libraries/fixture/linux/1/linux-1.jar")));
    }

    @Test
    void optiFineCatalogInstallRunsInstallerAndRepairsMissingOutput() throws Exception {
        startServer();
        serveVanilla();
        String source = """
                package optifine;
                import java.nio.file.Files;
                import java.nio.file.Path;
                public final class Installer {
                    public static void doInstall(java.io.File root) throws Exception {
                        Path base = root.toPath();
                        Path marker = base.resolve("runs.txt");
                        int run = Files.exists(marker) ? Integer.parseInt(Files.readString(marker).strip()) + 1 : 1;
                        Files.writeString(marker, Integer.toString(run));
                        String id = "test-OptiFine_HD_U_I6";
                        Path profile = base.resolve("versions").resolve(id).resolve(id + ".json");
                        Files.createDirectories(profile.getParent());
                        String libraries = run == 1 ? "[{\\"name\\":\\"optifine:OptiFine:1\\"}]" : "[]";
                        Files.writeString(profile, "{\\"id\\":\\"" + id + "\\",\\"type\\":\\"release\\","
                                + "\\"mainClass\\":\\"fixture.Main\\",\\"inheritsFrom\\":\\"test\\","
                                + "\\"libraries\\":" + libraries + "}");
                    }
                }
                """;
        byte[] jar = fixtureJar("optifine.Installer", source, null, Map.of());
        String jarHash = sha1(jar);
        server.createContext("/optifine/test/HD_U/I6", exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("X-BMCLAPI-Hash", jarHash);
                exchange.sendResponseHeaders(200, jar.length);
                exchange.getResponseBody().write(jar);
            }
        });

        Path cache = temp.resolve("cache");
        var version = new OptiFineVersion("test", "HD_U", "I6", "OptiFine.jar", null);
        Installation installed = launcher(cache).installOptiFine(version, temp.resolve("game"));

        assertEquals("test-OptiFine_HD_U_I6", installed.version().id());
        assertEquals(new VersionInfo("test-OptiFine_HD_U_I6", "release", 17), installed.version());
        Path root = cache.resolve("loaders/optifine/test")
                .resolve(ArtifactStore.hash(cache.resolve("installers/optifine/test/HD_U/I6/installer.jar"), "SHA-256"));
        assertEquals("2", Files.readString(root.resolve("runs.txt")), "installer must run once more for repair");
        assertEquals("test-OptiFine_HD_U_I6", Files.readString(root.resolve(".installed")));
    }

    @Test
    void optiFineLocalInstallerJarOverloadInstallsProfile() throws Exception {
        startServer();
        serveVanilla();
        String source = """
                package optifine;
                import java.nio.file.Files;
                import java.nio.file.Path;
                public final class Installer {
                    public static void doInstall(java.io.File root) throws Exception {
                        String id = "test-OptiFine_HD_U_I6";
                        Path profile = root.toPath().resolve("versions").resolve(id).resolve(id + ".json");
                        Files.createDirectories(profile.getParent());
                        Files.writeString(profile, "{\\"id\\":\\"" + id + "\\",\\"type\\":\\"release\\","
                                + "\\"mainClass\\":\\"fixture.Main\\",\\"inheritsFrom\\":\\"test\\",\\"libraries\\":[]}");
                    }
                }
                """;
        byte[] jar = fixtureJar("optifine.Installer", source, null, Map.of());
        Path local = temp.resolve("OptiFine-installer.jar");
        Files.write(local, jar);

        Path cache = temp.resolve("cache");
        Installation installed = launcher(cache).installOptiFine("test", local, temp.resolve("game"));

        assertEquals("test-OptiFine_HD_U_I6", installed.version().id());
        assertTrue(Files.isRegularFile(cache.resolve("loaders/optifine/test")
                .resolve(ArtifactStore.hash(local, "SHA-256")).resolve(".installed")));
    }

    private static byte[] fixtureJar(String classFile, String source, String mainClass, Map<String, byte[]> extra)
            throws Exception {
        Path work = Files.createTempDirectory("fixture-compile");
        Path sourceFile = work.resolve(classFile.substring(classFile.lastIndexOf('.') + 1) + ".java");
        Files.writeString(sourceFile, source);
        Path classes = Files.createDirectories(work.resolve("classes"));
        assertNotNull(ToolProvider.getSystemJavaCompiler(), "Tests require a JDK compiler");
        int result = ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "-d", classes.toString(), "-cp", System.getProperty("java.class.path"), sourceFile.toString());
        assertEquals(0, result, "Fixture source should compile");
        Path classPath = classes.resolve(classFile.replace('.', '/') + ".class");
        byte[] classBytes = Files.readAllBytes(classPath);

        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (mainClass != null) {
            manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, mainClass);
        }
        var output = new java.io.ByteArrayOutputStream();
        try (var jar = new JarOutputStream(output, manifest)) {
            jar.putNextEntry(new JarEntry(classFile.replace('.', '/') + ".class"));
            jar.write(classBytes);
            jar.closeEntry();
            for (var entry : extra.entrySet()) {
                jar.putNextEntry(new JarEntry(entry.getKey()));
                jar.write(entry.getValue());
                jar.closeEntry();
            }
        }
        return output.toByteArray();
    }
}
