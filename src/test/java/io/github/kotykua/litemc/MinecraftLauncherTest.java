package io.github.kotykua.litemc;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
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
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class MinecraftLauncherTest {
    final Map<String, byte[]> routes = new ConcurrentHashMap<>();
    final Map<String, Integer> statuses = new ConcurrentHashMap<>();
    @TempDir
    Path temp;
    HttpServer server;
    URI base;

    private static String run(Installation installed, LaunchOptions options, String playerName) throws Exception {
        Process game = installed.launch(options, playerName);
        try {
            assertTrue(game.waitFor(20, TimeUnit.SECONDS), "Fixture client did not exit");
            String output = new String(game.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(0, game.exitValue(), output);
            return output;
        } finally {
            game.destroyForcibly();
        }
    }

    // --- tests merged from LauncherTest ---

    private static byte[] jdkZip() throws IOException {
        var out = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("jdk-17.0.5+8/bin/java"));
            zip.write("fake java".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return out.toByteArray();
    }

    private static byte[] adoptiumCatalog(int major, String filename, String downloadUrl, String sha256) {
        return new Gson().toJson(List.of(Map.of(
                "version", "17.0.5+8",
                "files", List.of(Map.of("filename", filename, "download_url", downloadUrl,
                        "checksum", "sha256:" + sha256))))).getBytes(StandardCharsets.UTF_8);
    }

    private static String sha256Hex(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static Path javaExecutable() {
        String name = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        return Path.of(System.getProperty("java.home"), "bin", name);
    }

    private static String sha1(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes));
    }

    // --- tests merged from LauncherAdvancedTest ---

    private static byte[] json(Object value) {
        return new com.google.gson.Gson().toJson(value).getBytes(StandardCharsets.UTF_8);
    }

    private static Map<String, Object> versionEntry(String id, String url, byte[] body) throws Exception {
        return new LinkedHashMap<>(Map.of("id", id, "type", "release",
                "url", url, "sha1", sha1(body)));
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

    private static byte[] mrpackZip(String indexJson, Map<String, byte[]> files) throws IOException {
        var out = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(out)) {
            if (indexJson != null) {
                zip.putNextEntry(new ZipEntry("modrinth.index.json"));
                zip.write(indexJson.getBytes(StandardCharsets.UTF_8));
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

    private static String sha512(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(data));
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    @Test
    void installsLaunchesAndRepairsModernClient() throws Exception {
        Path cache = temp.resolve("cache with spaces");
        Path instance = temp.resolve("game $directory");
        List<InstallProgress> progress = new ArrayList<>();

        MinecraftLauncher launcher;
        try (var fixture = new Fixture(false, null)) {
            launcher = fixture.launcher(cache);
            assertEquals("test", launcher.versions().latestRelease());
            assertEquals(17, launcher.versionInfo("test").javaMajorVersion());

            Installation installed = launcher.install("test", instance, progress::add);
            assertEquals(new VersionInfo("test", "release", 17), installed.version());
            assertEquals(instance.toAbsolutePath().normalize(), installed.gameDirectory());
            assertEquals(4, progress.size());
            assertTrue(progress.stream().allMatch(InstallProgress::downloaded));
            assertEquals(4, progress.get(progress.size() - 1).completed());
            assertEquals("fixture asset", Files.readString(instance.resolve("resources/text/example.txt")));
            assertEquals("fixture asset", Files.readString(cache.resolve("assets/virtual/test/text/alias.txt")));
            assertFalse(Files.exists(cache.resolve("libraries/windows.jar")));

            var options = new LaunchOptions(javaExecutable(), 256,
                    new LaunchOptions.Resolution(720, 480), List.of("-Dlitemc.fixture=true"));
            String output = run(installed, options, "Test.Player-1!");
            assertTrue(output.contains("ARGS=[--width, 720, --height, 480, --gameDir, " + instance
                    + ", Test.Player-1!, "), output);
            assertTrue(output.contains("LOGGING=client logging configuration"), output);
            assertTrue(output.contains("EXTRA=true"), output);

            Path client = cache.resolve("versions/test/test.jar");
            byte[] corrupted = Files.readAllBytes(client);
            corrupted[0] ^= 1;
            Files.write(client, corrupted);
            progress.clear();
            launcher.install("test", instance, progress::add);
            assertEquals(List.of(client), progress.stream().filter(InstallProgress::downloaded)
                    .map(InstallProgress::file).toList());
        }

        assertEquals("test", launcher.versions().latestSnapshot());
        progress.clear();
        Installation installed = launcher.install("test", instance, progress::add);
        assertEquals(4, progress.size());
        assertTrue(progress.stream().noneMatch(InstallProgress::downloaded));

        String output = run(installed, new LaunchOptions(javaExecutable(), 256), "TestPlayer");
        assertTrue(output.contains("ARGS=[--gameDir, " + instance
                + ", TestPlayer, bb77495aa7403169a23869654c8bd2c1, 0, legacy]"), output);
    }

    // --- tests merged from LauncherCatalogApiTest ---

    @Test
    void extractsLegacyNativesAndExpandsSessionArguments() throws Exception {
        try (var fixture = new Fixture(true, "native.bin")) {
            var launcher = fixture.launcher(temp.resolve("cache"));
            assertEquals(8, launcher.versionInfo("test").javaMajorVersion());
            Installation installed = launcher.install("test", temp.resolve("legacy"));
            var options = new LaunchOptions(javaExecutable(), 256);
            String output = run(installed, options, "TestPlayer");
            assertTrue(output.contains("ARGS=[TestPlayer, token:0:bb77495aa7403169a23869654c8bd2c1]"), output);
            assertTrue(output.contains("NATIVE=native contents"), output);
            assertTrue(output.contains("IGNORED=false"), output);
        }
    }

    @Test
    void installsLoaderProfileWithInheritedArgumentsAndReplacementLibrary() throws Exception {
        Path cache = temp.resolve("overlay-cache");
        Path instance = temp.resolve("modded");
        try (var fixture = new Fixture(false, null)) {
            Path profile = cache.resolve("metadata/FABRIC/test/2.0.json");
            Files.createDirectories(profile.getParent());
            String artifactPath = "fixture/linux/2.0/linux-2.0.jar";
            byte[] artifact = Fixture.archive(Map.of());
            fixture.routes.put("/maven/" + artifactPath, artifact);
            fixture.routes.put("/maven/" + artifactPath + ".sha1", Fixture.bytes(Fixture.sha1(artifact)));
            Files.write(profile, Fixture.json(Map.of("id", "loader-test", "inheritsFrom", "test",
                    "mainClass", TinyClient.class.getName(),
                    "arguments", Map.of("jvm", List.of("-Dlitemc.fixture=loader"), "game", List.of("--fixture-loader")),
                    "libraries", List.of(Map.of("name", "fixture:linux:2.0",
                            "url", fixture.base.resolve("maven/").toString())))));

            var launcher = fixture.launcher(cache);
            Installation installed = launcher.install(Loader.FABRIC, "test", "2.0", instance);
            assertEquals(new VersionInfo("loader-test", "release", 17), installed.version());
            Path library = cache.resolve("libraries").resolve(artifactPath);
            assertArrayEquals(artifact, Files.readAllBytes(library));
            assertFalse(Files.exists(cache.resolve("libraries/linux.jar")));
            byte[] corrupted = artifact.clone();
            corrupted[0] ^= 1;
            Files.write(library, corrupted);
            installed = launcher.install(Loader.FABRIC, "test", "2.0", instance);
            assertArrayEquals(artifact, Files.readAllBytes(library));
            String output = run(installed, new LaunchOptions(javaExecutable(), 256), "TestPlayer");
            assertTrue(output.contains("ARGS=[--gameDir, " + instance
                    + ", TestPlayer, bb77495aa7403169a23869654c8bd2c1, 0, legacy, --fixture-loader]"), output);
            assertTrue(output.contains("EXTRA=loader"), output);
        }
    }

    @Test
    void rejectsInvalidPlayerNames() throws Exception {
        try (var fixture = new Fixture(false, null)) {
            var installed = fixture.launcher(temp.resolve("cache")).install("test", temp.resolve("game"));
            var options = new LaunchOptions(javaExecutable(), 256);
            assertThrows(IllegalArgumentException.class, () -> installed.launch(options, ""));
            assertThrows(IllegalArgumentException.class, () -> installed.launch(options, "not a name"));
            assertThrows(IllegalArgumentException.class, () -> installed.launch(options, "PlayerNameTooLong"));
        }
    }

    // --- test merged from PublicApiContractTest ---

    @Test
    void rejectsNativeEntriesOutsideTheGameRunDirectory() throws Exception {
        Path cache = temp.resolve("cache");
        try (var fixture = new Fixture(true, "../outside.bin")) {
            var installed = fixture.launcher(cache).install("test", temp.resolve("game"));
            var options = new LaunchOptions(javaExecutable(), 256);
            assertThrows(IOException.class, () -> installed.launch(options, "TestPlayer"));
            try (var files = Files.list(cache.resolve("natives"))) {
                assertEquals(0, files.count());
            }
        }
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

    // --- shared helpers ---

    @Test
    void corruptedCachedCatalogIsDiscardedAndReplaced() throws Exception {
        startServer();
        statuses.put("/manifest", 500);
        Path cache = temp.resolve("cache");
        Files.createDirectories(cache);
        Path manifest = cache.resolve("version-manifest-v2.json");
        Files.writeString(manifest, "{ broken");
        assertThrows(IOException.class, () -> launcher(cache).versions());
        assertFalse(Files.isRegularFile(manifest));

        statuses.remove("/manifest");
        serveVanilla();
        assertEquals("test", launcher(cache).versions().latestRelease());
        assertTrue(Files.isRegularFile(manifest));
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
        MinecraftLauncher instance = launcher(temp.resolve("cache"));

        IOException wrongFailure = assertThrows(IOException.class, () -> instance.versionInfo("wrong"));
        assertTrue(wrongFailure.getMessage().contains("does not match"), wrongFailure.toString());
        IOException childFailure = assertThrows(IOException.class, () -> instance.versionInfo("child"));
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

    @Test
    void publicLoaderVersionsReturnsOrderedFabricAndQuiltVersions() throws Exception {
        startServer();
        routes.put("/fabric/1.20.1",
                "[{\"loader\":{\"version\":\"0.16.14\"}},{\"loader\":{\"version\":\"0.16.13\"}}]".getBytes(StandardCharsets.UTF_8));
        routes.put("/quilt/1.20.1", "[{\"loader\":{\"version\":\"0.27.1\"}}]".getBytes(StandardCharsets.UTF_8));
        MinecraftLauncher instance = launcher(temp.resolve("cache"));
        assertEquals(java.util.List.of("0.16.14", "0.16.13"), instance.loaderVersions(Loader.FABRIC, "1.20.1"));
        assertEquals(java.util.List.of("0.27.1"), instance.loaderVersions(Loader.QUILT, "1.20.1"));
    }

    @Test
    void publicOptifineListingSupportsAllAndVersionSpecificResults() throws Exception {
        startServer();
        routes.put("/optifine/versionList",
                "[{\"mcversion\":\"1.20.1\",\"type\":\"HD_U\",\"patch\":\"I6\",\"filename\":\"OptiFine.jar\",\"forge\":\"Forge\"}]".getBytes(StandardCharsets.UTF_8));
        routes.put("/optifine/1.20.1",
                "[{\"mcversion\":\"1.20.1\",\"type\":\"HD_U_I6\",\"patch\":\"pre1\",\"filename\":\"preview.jar\"}]".getBytes(StandardCharsets.UTF_8));
        MinecraftLauncher instance = launcher(temp.resolve("cache"));
        assertEquals(java.util.List.of(new OptiFineVersion("1.20.1", "HD_U", "I6", "OptiFine.jar", "Forge")),
                instance.optiFineVersions());
        assertEquals(java.util.List.of(new OptiFineVersion("1.20.1", "HD_U_I6", "pre1", "preview.jar", null)),
                instance.optiFineVersions("1.20.1"));
        assertTrue(instance.optiFineVersions("1.20.1").get(0).isPreview());
    }

    @Test
    void catalogPublicMethodsRejectInvalidInputsAndMalformedResponses() throws Exception {
        startServer();
        assertThrows(IllegalArgumentException.class,
                () -> launcher(temp.resolve("cache")).loaderVersions(Loader.FABRIC, "../escape"));
        assertThrows(IllegalArgumentException.class,
                () -> launcher(temp.resolve("cache")).optiFineVersions("../escape"));
    }

    @Test
    void loginMicrosoftRejectsNullArguments() {
        var launcher = new MinecraftLauncher(temp.resolve("cache"));
        assertThrows(NullPointerException.class, () -> launcher.loginMicrosoft(null, p -> {
        }));
        assertThrows(NullPointerException.class, () -> launcher.loginMicrosoft("client", null));
        assertThrows(NullPointerException.class,
                () -> launcher.loginMicrosoft(null, temp.resolve("dir"), p -> {
                }));
        assertThrows(NullPointerException.class,
                () -> launcher.loginMicrosoft("client", null, p -> {
                }));
        assertThrows(NullPointerException.class,
                () -> launcher.loginMicrosoft("client", temp.resolve("dir"), null));
    }

    @Test
    void launcherRejectsInvalidPublicApiArgumentsBeforeNetworkAccess() {
        var launcher = new MinecraftLauncher(temp.resolve("cache"));
        assertThrows(NullPointerException.class, () -> launcher.versionInfo(null));
        assertThrows(NullPointerException.class, () -> launcher.install(null, temp.resolve("game")));
        assertThrows(NullPointerException.class, () -> launcher.install("1.20.1", null));
        assertThrows(NullPointerException.class, () -> launcher.install("1.20.1", temp.resolve("game"), null));
        assertThrows(NullPointerException.class, () -> launcher.loaderVersions(null, "1.20.1"));
        assertThrows(IllegalArgumentException.class, () -> launcher.loaderVersions(Loader.FABRIC, "../bad"));
        assertThrows(NullPointerException.class,
                () -> launcher.install(null, "1.20.1", "1.0", temp.resolve("game")));
        assertThrows(NullPointerException.class,
                () -> launcher.install(Loader.FABRIC, "1.20.1", "1.0", temp.resolve("game"), null));
        assertThrows(NullPointerException.class,
                () -> launcher.installOptiFine((OptiFineVersion) null, temp.resolve("game")));
        assertThrows(NullPointerException.class,
                () -> launcher.installOptiFine(new OptiFineVersion("1.20.1", "HD_U", "I6", null, null),
                        temp.resolve("game"), null));
        assertThrows(NullPointerException.class,
                () -> launcher.installOptiFine("1.20.1", null, temp.resolve("game")));
        assertThrows(java.io.IOException.class,
                () -> launcher.installOptiFine("1.20.1", temp.resolve("missing.jar"), temp.resolve("game")));
        assertThrows(IllegalArgumentException.class,
                () -> launcher.installOptiFine("../bad", temp.resolve("installer.jar"), temp.resolve("game"), p -> {
                }));
    }

    @Test
    void installJdkDownloadsVerifiesAndExtractsTemurin() throws Exception {
        startServer();
        byte[] archive = jdkZip();
        String sha256 = sha256Hex(archive);
        routes.put("/adoptium/17/hotspot", adoptiumCatalog(17,
                "OpenJDK17U-jdk_x64_linux_hotspot_17.0.5_8.zip",
                base.resolve("jdk.zip").toString(), sha256));
        routes.put("/jdk.zip", archive);

        Path cache = temp.resolve("cache");
        MinecraftLauncher launcher = new MinecraftLauncher(cache, base.resolve("manifest"), base.resolve("objects/"),
                new Platform("linux", "6.12", "amd64"), endpoints(), base.resolve("optifine/"),
                base.resolve("adoptium/"), ModrinthCatalog.API,
                CurseForgeCatalog.API, null);

        Path jdk = launcher.installJdk();
        assertEquals(cache.resolve("jdks/temurin-17.0.5+8"), jdk);
        assertTrue(Files.isRegularFile(jdk.resolve("bin/java")));
        assertEquals("fake java", Files.readString(jdk.resolve("bin/java")));
        assertTrue(Files.isRegularFile(jdk.resolve(".installed")));

        // repeat install is a no-op thanks to the marker
        assertEquals(jdk, launcher.installJdk(17));
    }

    @Test
    void installJdkForUsesMinecraftVersionJavaRequirement() throws Exception {
        startServer();
        serveVanilla();
        byte[] archive = jdkZip();
        String sha256 = sha256Hex(archive);
        routes.put("/adoptium/17/hotspot", adoptiumCatalog(17,
                "OpenJDK17U-jdk_x64_linux_hotspot_17.0.5_8.zip",
                base.resolve("jdk.zip").toString(), sha256));
        routes.put("/jdk.zip", archive);

        Path cache = temp.resolve("cache");
        MinecraftLauncher launcher = new MinecraftLauncher(cache, base.resolve("manifest"), base.resolve("objects/"),
                new Platform("linux", "6.12", "amd64"), endpoints(), base.resolve("optifine/"),
                base.resolve("adoptium/"), ModrinthCatalog.API,
                CurseForgeCatalog.API, null);

        Path jdk = launcher.installJdkFor("test");
        assertEquals(cache.resolve("jdks/temurin-17.0.5+8"), jdk);
        assertTrue(Files.isRegularFile(jdk.resolve("bin/java")));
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

    private Map<String, Object> file(String path, byte[] data) throws Exception {
        routes.put(path, data);
        return new LinkedHashMap<>(Map.of("url", base.resolve(path.substring(1)).toString(),
                "size", data.length, "sha1", sha1(data)));
    }

    /**
     * Serves a minimal standalone vanilla version "test" with no assets.
     */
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

    @Test
    void modrinthProjectsListsProjectsOfRequestedCategory() throws Exception {
        startServer();
        routes.put("/modrinth/search", json(Map.of("hits", List.of(Map.of(
                "project_id", "AANobbMI", "project_type", "mod", "slug", "sodium", "title", "Sodium")))));
        var launcher = modrinthLauncher(temp.resolve("cache"));
        var projects = launcher.modrinthProjects("mod");
        assertEquals(List.of(new ModrinthProject("AANobbMI", "sodium", "Sodium", "mod")), projects);
        assertThrows(IllegalArgumentException.class, () -> launcher.modrinthProjects("world"));
    }

    @Test
    void modrinthProjectsPassesSearchQuery() throws Exception {
        startServer();
        routes.put("/modrinth/search", json(Map.of("hits", List.of(Map.of(
                "project_id", "AANobbMI", "project_type", "mod", "slug", "sodium", "title", "Sodium")))));
        var launcher = modrinthLauncher(temp.resolve("cache"));
        var projects = launcher.modrinthProjects("mod", "sodium");
        assertEquals(List.of(new ModrinthProject("AANobbMI", "sodium", "Sodium", "mod")), projects);
    }

    @Test
    void modrinthVersionsFiltersByExactMinecraftVersion() throws Exception {
        startServer();
        var version = Map.of("id", "Q5eO2uNw", "version_number", "mc1.20.1-0.5.13", "version_type", "release",
                "game_versions", List.of("1.20.1"), "loaders", List.of("fabric"), "files", List.of());
        routes.put("/modrinth/project/sodium/version", json(List.of(version)));
        var launcher = modrinthLauncher(temp.resolve("cache"));
        var versions = launcher.modrinthVersions("sodium", "1.20.1");
        assertEquals(1, versions.size());
        assertEquals("mc1.20.1-0.5.13", versions.get(0).versionNumber());
        assertEquals("release", versions.get(0).versionType());
        assertTrue(launcher.modrinthVersions("sodium", "1.20.2").isEmpty());
    }

    @Test
    void installModrinthDownloadsFilesIntoGameDirectory() throws Exception {
        startServer();
        byte[] mod = "sodium-bytes".getBytes(StandardCharsets.UTF_8);
        var modFile = file("/files/sodium.jar", mod);
        var version = Map.of("id", "Q5eO2uNw", "version_number", "mc1.20.1-0.5.13", "version_type", "release",
                "game_versions", List.of("1.20.1"), "loaders", List.of("fabric"),
                "files", List.of(Map.of("filename", "sodium.jar", "url", modFile.get("url"),
                        "hashes", Map.of("sha1", modFile.get("sha1")),
                        "size", mod.length, "primary", true)));
        routes.put("/modrinth/project/sodium/version", json(List.of(version)));

        var launcher = modrinthLauncher(temp.resolve("cache"));
        var progress = new ArrayList<InstallProgress>();
        List<Path> installed = launcher.installModrinth("mod", "sodium", "1.20.1",
                temp.resolve("game"), progress::add);
        assertEquals(1, installed.size());
        assertEquals(temp.resolve("game/mods/sodium.jar"), installed.get(0));
        assertArrayEquals(mod, Files.readAllBytes(installed.get(0)));
        assertEquals(1, progress.size());
        InstallProgress last = progress.get(progress.size() - 1);
        assertEquals(1, last.completed());
        assertEquals(1, last.total());
        assertEquals(installed.get(0), last.file());
        assertTrue(last.downloaded());
    }

    @Test
    void installModrinthDownloadsFilesThroughFourArgumentOverload() throws Exception {
        startServer();
        byte[] mod = "sodium-bytes".getBytes(StandardCharsets.UTF_8);
        var modFile = file("/files/sodium.jar", mod);
        var version = Map.of("id", "Q5eO2uNw", "version_number", "mc1.20.1-0.5.13", "version_type", "release",
                "game_versions", List.of("1.20.1"), "loaders", List.of("fabric"),
                "files", List.of(Map.of("filename", "sodium.jar", "url", modFile.get("url"),
                        "hashes", Map.of("sha1", modFile.get("sha1")),
                        "size", mod.length, "primary", true)));
        routes.put("/modrinth/project/sodium/version", json(List.of(version)));

        var launcher = modrinthLauncher(temp.resolve("cache"));
        List<Path> installed = launcher.installModrinth("mod", "sodium", "1.20.1", temp.resolve("game"));
        assertEquals(List.of(temp.resolve("game/mods/sodium.jar")), installed);
        assertArrayEquals(mod, Files.readAllBytes(installed.get(0)));
    }

    @Test
    void installModrinthRejectsWhenNoVersionSupportsMinecraft() throws Exception {
        startServer();
        routes.put("/modrinth/project/sodium/version", json(List.of()));
        var launcher = modrinthLauncher(temp.resolve("cache"));
        IOException thrown = assertThrows(IOException.class, () ->
                launcher.installModrinth("mod", "sodium", "1.20.2", temp.resolve("game")));
        assertTrue(thrown.getMessage().contains("No Modrinth version of sodium supports Minecraft 1.20.2"));
        assertThrows(NullPointerException.class,
                () -> launcher.installModrinth("mod", "sodium", "1.20.1", temp.resolve("game"), null));
    }

    @Test
    void installModrinthRejectsVersionWithoutFiles() throws Exception {
        startServer();
        var version = Map.of("id", "Q5eO2uNw", "version_number", "mc1.20.1-0.5.13", "version_type", "release",
                "game_versions", List.of("1.20.1"), "loaders", List.of("fabric"), "files", List.of());
        routes.put("/modrinth/project/sodium/version", json(List.of(version)));
        var launcher = modrinthLauncher(temp.resolve("cache"));
        IOException thrown = assertThrows(IOException.class, () ->
                launcher.installModrinth("mod", "sodium", "1.20.1", temp.resolve("game")));
        assertTrue(thrown.getMessage().contains("has no files"));
    }

    @Test
    void curseForgeProjectsListsProjectsOfRequestedClass() throws Exception {
        startServer();
        routes.put("/curseforge/mods/search", json(Map.of("data", List.of(Map.of(
                "id", 238222, "name", "Sodium", "slug", "sodium", "gameId", 432, "classId", 6)))));
        var launcher = curseforgeLauncher(temp.resolve("cache"));
        var projects = launcher.curseForgeProjects("mod");
        assertEquals(List.of(new CurseForgeProject("238222", "Sodium", "sodium", 432, 6)), projects);
        assertThrows(IllegalArgumentException.class, () -> launcher.curseForgeProjects("worldloader"));
    }

    @Test
    void curseForgeProjectsPassesSearchQuery() throws Exception {
        startServer();
        routes.put("/curseforge/mods/search", json(Map.of("data", List.of(Map.of(
                "id", 238222, "name", "Sodium", "slug", "sodium", "gameId", 432, "classId", 6)))));
        var launcher = curseforgeLauncher(temp.resolve("cache"));
        var projects = launcher.curseForgeProjects("mod", "sodium");
        assertEquals(List.of(new CurseForgeProject("238222", "Sodium", "sodium", 432, 6)), projects);
    }

    @Test
    void curseForgeFilesListsFilesThatSupportTheMinecraftVersion() throws Exception {
        startServer();
        byte[] mod = "sodium-bytes".getBytes(StandardCharsets.UTF_8);
        var modFile = file("/curseforge/files/sodium.jar", mod);
        routes.put("/curseforge/mods/search", json(Map.of("data", List.of(Map.of(
                "id", 238222, "name", "Sodium", "slug", "sodium", "gameId", 432, "classId", 6)))));
        routes.put("/curseforge/mods/238222/files", json(Map.of("data", List.of(Map.of(
                "id", 5, "modId", 238222, "fileName", "sodium.jar", "releaseType", 1,
                "gameVersions", List.of("1.20.1"), "isAvailable", true, "isServerPack", false,
                "hashes", List.of(Map.of("algo", 1, "value", modFile.get("sha1"))),
                "fileLength", mod.length, "downloadUrl", modFile.get("url"))))));
        var launcher = curseforgeLauncher(temp.resolve("cache"));
        var files = launcher.curseForgeFiles("mod", "sodium", "1.20.1");
        assertEquals(1, files.size());
        assertEquals("sodium.jar", files.get(0).fileName());
        assertTrue(files.get(0).gameVersions().contains("1.20.1"));
    }

    @Test
    void installCurseForgeDownloadsFilesIntoClassFolder() throws Exception {
        startServer();
        byte[] mod = "sodium-bytes".getBytes(StandardCharsets.UTF_8);
        var modFile = file("/curseforge/files/sodium.jar", mod);
        routes.put("/curseforge/mods/search", json(Map.of("data", List.of(Map.of(
                "id", 238222, "name", "Sodium", "slug", "sodium", "gameId", 432, "classId", 6)))));
        routes.put("/curseforge/mods/238222/files", json(Map.of("data", List.of(Map.of(
                "id", 5, "modId", 238222, "fileName", "sodium.jar", "releaseType", 1,
                "gameVersions", List.of("1.20.1"), "isAvailable", true, "isServerPack", false,
                "hashes", List.of(Map.of("algo", 1, "value", modFile.get("sha1"))),
                "fileLength", mod.length, "downloadUrl", modFile.get("url"))))));

        var launcher = curseforgeLauncher(temp.resolve("cache"));
        var progress = new ArrayList<InstallProgress>();
        List<Path> installed = launcher.installCurseForge("mod", "sodium", "1.20.1",
                temp.resolve("game"), progress::add);
        assertEquals(List.of(temp.resolve("game/mods/sodium.jar")), installed);
        assertArrayEquals(mod, Files.readAllBytes(installed.get(0)));
        assertEquals(1, progress.size());
        assertTrue(progress.get(0).downloaded());
    }

    @Test
    void installCurseForgeRejectsWhenNoFileSupportsMinecraftVersion() throws Exception {
        startServer();
        routes.put("/curseforge/mods/search", json(Map.of("data", List.of(Map.of(
                "id", 238222, "name", "Sodium", "slug", "sodium", "gameId", 432, "classId", 6)))));
        routes.put("/curseforge/mods/238222/files", json(Map.of("data", List.of(Map.of(
                "id", 5, "modId", 238222, "fileName", "sodium.jar", "releaseType", 1,
                "gameVersions", List.of("1.19.4"), "isAvailable", true, "isServerPack", false,
                "hashes", List.of(Map.of("algo", 1, "value", "0".repeat(40))),
                "fileLength", 1, "downloadUrl", "https://cdn.modrinth.com/sodium.jar")))));

        var launcher = curseforgeLauncher(temp.resolve("cache"));
        IOException thrown = assertThrows(IOException.class, () ->
                launcher.installCurseForge("mod", "sodium", "1.20.1", temp.resolve("game")));
        assertTrue(thrown.getMessage().contains("No CurseForge release files of sodium support Minecraft 1.20.1"));
    }

    @Test
    void installModpackInstallsClientLoadersAndDeployedFiles() throws Exception {
        startServer();
        serveVanilla();
        byte[] mod = "sodium".getBytes(StandardCharsets.UTF_8);
        byte[] override = "override".getBytes(StandardCharsets.UTF_8);
        file("/files/sodium.jar", mod);
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(Map.of(
                        "path", "mods/sodium.jar",
                        "hashes", Map.of("sha1", sha1(mod), "sha512", sha512(mod)),
                        "downloads", List.of(base.resolve("files/sodium.jar").toString()),
                        "fileSize", (long) mod.length)),
                "dependencies", Map.of("minecraft", "test"));
        byte[] pack = mrpackZip(new Gson().toJson(index), Map.of("overrides/structure.txt", override));
        file("/files/pack.mrpack", pack);
        var version = Map.of("id", "P1", "version_number", "1.0", "version_type", "release",
                "game_versions", List.of("test"), "loaders", List.of(),
                "files", List.of(Map.of("filename", "pack.mrpack",
                        "url", base.resolve("files/pack.mrpack").toString(),
                        "hashes", Map.of("sha1", sha1(pack)),
                        "size", pack.length, "primary", true)));
        routes.put("/modrinth/project/pack/version", json(List.of(version)));

        var launcher = modrinthLauncher(temp.resolve("cache"));
        ModpackInstallation installed = launcher.installModpack("pack", "test", temp.resolve("game"));
        assertEquals(new VersionInfo("test", "release", 17), installed.installation().version());
        assertEquals(temp.resolve("game").toAbsolutePath().normalize(), installed.installation().gameDirectory());
        assertEquals(2, installed.files().size());
        assertEquals(temp.resolve("game/mods/sodium.jar"), installed.files().get(0));
        assertArrayEquals(mod, Files.readAllBytes(installed.files().get(0)));
        assertEquals(temp.resolve("game/structure.txt"), installed.files().get(1));
        assertArrayEquals(override, Files.readAllBytes(installed.files().get(1)));
        assertEquals("packid", installed.index().versionId());
        assertEquals(Map.of("minecraft", "test"), installed.index().dependencies());
        assertTrue(Files.isRegularFile(temp.resolve("cache/modpacks/P1/pack.mrpack")));
    }

    @Test
    void installModpackFromLocalFileRunsFullCycle() throws Exception {
        startServer();
        serveVanilla();
        byte[] mod = "sodium".getBytes(StandardCharsets.UTF_8);
        byte[] override = "override".getBytes(StandardCharsets.UTF_8);
        file("/files/sodium.jar", mod);
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(Map.of(
                        "path", "mods/sodium.jar",
                        "hashes", Map.of("sha1", sha1(mod), "sha512", sha512(mod)),
                        "downloads", List.of(base.resolve("files/sodium.jar").toString()),
                        "fileSize", (long) mod.length)),
                "dependencies", Map.of("minecraft", "test"));
        byte[] pack = mrpackZip(new Gson().toJson(index), Map.of("overrides/structure.txt", override));
        Path packFile = temp.resolve("pack.mrpack");
        Files.write(packFile, pack);

        var launcher = modrinthLauncher(temp.resolve("cache"));
        var progress = new ArrayList<InstallProgress>();
        ModpackInstallation installed = launcher.installModpack(packFile, temp.resolve("game"), progress::add);
        assertEquals(new VersionInfo("test", "release", 17), installed.installation().version());
        assertEquals(temp.resolve("game").toAbsolutePath().normalize(), installed.installation().gameDirectory());
        assertEquals("packid", installed.index().versionId());
        assertEquals(Map.of("minecraft", "test"), installed.index().dependencies());
        assertEquals(2, installed.files().size());
        assertEquals(temp.resolve("game/mods/sodium.jar"), installed.files().get(0));
        assertArrayEquals(mod, Files.readAllBytes(installed.files().get(0)));
        assertEquals(temp.resolve("game/structure.txt"), installed.files().get(1));
        assertArrayEquals(override, Files.readAllBytes(installed.files().get(1)));
        assertFalse(progress.isEmpty());
        assertFalse(Files.exists(temp.resolve("cache/modpacks")), "local pack must not be copied into the cache");
    }

    @Test
    void installModpackFromLocalFileInstallsLoaderDependency() throws Exception {
        startServer();
        serveVanilla();
        byte[] mod = "sodium".getBytes(StandardCharsets.UTF_8);
        file("/files/sodium.jar", mod);
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(Map.of(
                        "path", "mods/sodium.jar",
                        "hashes", Map.of("sha1", sha1(mod), "sha512", sha512(mod)),
                        "downloads", List.of(base.resolve("files/sodium.jar").toString()),
                        "fileSize", (long) mod.length)),
                "dependencies", Map.of("minecraft", "test", "fabric-loader", "0.16.14"));
        byte[] pack = mrpackZip(new Gson().toJson(index), Map.of());
        Path packFile = temp.resolve("pack.mrpack");
        Files.write(packFile, pack);
        routes.put("/fabric/test",
                "[{\"loader\":{\"version\":\"0.16.14\"}}]".getBytes(StandardCharsets.UTF_8));
        Path profile = temp.resolve("cache").resolve("metadata/FABRIC/test/0.16.14.json");
        Files.createDirectories(profile.getParent());
        String artifactPath = "fixture/linux/2.0/linux-2.0.jar";
        byte[] artifact = Fixture.archive(Map.of());
        file("/maven/" + artifactPath, artifact);
        file("/maven/" + artifactPath + ".sha1", sha1(artifact).getBytes(StandardCharsets.UTF_8));
        Files.writeString(profile, new Gson().toJson(Map.of(
                "id", "loader-test", "inheritsFrom", "test",
                "mainClass", TinyClient.class.getName(),
                "libraries", List.of(Map.of("name", "fixture:linux:2.0",
                        "url", base.resolve("maven/").toString())))));

        var launcher = modrinthLauncher(temp.resolve("cache"));
        ModpackInstallation installed = launcher.installModpack(packFile, temp.resolve("game"));
        assertEquals(new VersionInfo("loader-test", "release", 17), installed.installation().version());
        assertEquals(1, installed.files().size());
        assertEquals(temp.resolve("game/mods/sodium.jar"), installed.files().get(0));
        assertArrayEquals(mod, Files.readAllBytes(installed.files().get(0)));
    }

    @Test
    void installModpackFromLocalFileSkipsOptionalFiles() throws Exception {
        startServer();
        serveVanilla();
        byte[] mod = "sodium".getBytes(StandardCharsets.UTF_8);
        byte[] optional = "optional".getBytes(StandardCharsets.UTF_8);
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
                                "downloads", List.of(base.resolve("files/sodium.jar").toString()),
                                "fileSize", (long) mod.length),
                        Map.of(
                                "path", "optional.txt",
                                "hashes", Map.of("sha1", sha1(optional), "sha512", sha512(optional)),
                                "env", Map.of("client", "optional"),
                                "downloads", List.of(base.resolve("files/optional.txt").toString()),
                                "fileSize", (long) optional.length)),
                "dependencies", Map.of("minecraft", "test"));
        byte[] pack = mrpackZip(new Gson().toJson(index), Map.of());
        Path packFile = temp.resolve("pack.mrpack");
        Files.write(packFile, pack);

        var launcher = modrinthLauncher(temp.resolve("cache"));
        ModpackInstallation installed = launcher.installModpack(packFile, temp.resolve("game"), progress -> {
        }, false);
        assertEquals(1, installed.files().size());
        assertFalse(Files.exists(temp.resolve("game/optional.txt")));
    }

    @Test
    void installModpackFromLocalFileRejectsMissingAndInvalidFiles() throws Exception {
        startServer();
        serveVanilla();
        var launcher = modrinthLauncher(temp.resolve("cache"));
        IOException missing = assertThrows(IOException.class,
                () -> launcher.installModpack(temp.resolve("missing.mrpack"), temp.resolve("game")));
        assertTrue(missing.getMessage().contains("Modpack file not found"));

        Path notAPack = temp.resolve("pack.zip");
        Files.write(notAPack, new byte[0]);
        IOException extension = assertThrows(IOException.class,
                () -> launcher.installModpack(notAPack, temp.resolve("game")));
        assertTrue(extension.getMessage().contains("Modpack file not found"));

        assertThrows(NullPointerException.class, () -> launcher.installModpack(null, temp.resolve("game")));
        assertThrows(NullPointerException.class,
                () -> launcher.installModpack(temp.resolve("pack.mrpack"), temp.resolve("game"), null));

        byte[] broken = mrpackZip("{}", Map.of());
        Path packFile = temp.resolve("broken.mrpack");
        Files.write(packFile, broken);
        IOException failure = assertThrows(IOException.class,
                () -> launcher.installModpack(packFile, temp.resolve("game")));
        assertTrue(failure.getMessage().contains("Unsupported modpack format version"));
    }

    @Test
    void installModpackInstallsFabricLoaderFromDependencies() throws Exception {
        startServer();
        serveVanilla();
        byte[] mod = "sodium".getBytes(StandardCharsets.UTF_8);
        file("/files/sodium.jar", mod);
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(Map.of(
                        "path", "mods/sodium.jar",
                        "hashes", Map.of("sha1", sha1(mod), "sha512", sha512(mod)),
                        "downloads", List.of(base.resolve("files/sodium.jar").toString()),
                        "fileSize", (long) mod.length)),
                "dependencies", Map.of("minecraft", "test", "fabric-loader", "0.16.14"));
        byte[] pack = mrpackZip(new Gson().toJson(index), Map.of());
        file("/files/pack.mrpack", pack);
        var version = Map.of("id", "P1", "version_number", "1.0", "version_type", "release",
                "game_versions", List.of("test"), "loaders", List.of(),
                "files", List.of(Map.of("filename", "pack.mrpack",
                        "url", base.resolve("files/pack.mrpack").toString(),
                        "hashes", Map.of("sha1", sha1(pack)),
                        "size", pack.length, "primary", true)));
        routes.put("/modrinth/project/pack/version", json(List.of(version)));
        routes.put("/fabric/test",
                "[{\"loader\":{\"version\":\"0.16.14\"}}]".getBytes(StandardCharsets.UTF_8));
        Path profile = temp.resolve("cache").resolve("metadata/FABRIC/test/0.16.14.json");
        Files.createDirectories(profile.getParent());
        String artifactPath = "fixture/linux/2.0/linux-2.0.jar";
        byte[] artifact = Fixture.archive(Map.of());
        file("/maven/" + artifactPath, artifact);
        file("/maven/" + artifactPath + ".sha1", sha1(artifact).getBytes(StandardCharsets.UTF_8));
        Files.writeString(profile, new Gson().toJson(Map.of(
                "id", "loader-test", "inheritsFrom", "test",
                "mainClass", TinyClient.class.getName(),
                "arguments", Map.of("jvm", List.of("-Dlitemc.fixture=loader"), "game", List.of("--fixture-loader")),
                "libraries", List.of(Map.of("name", "fixture:linux:2.0",
                        "url", base.resolve("maven/").toString())))));

        var launcher = modrinthLauncher(temp.resolve("cache"));
        ModpackInstallation installed = launcher.installModpack("pack", "test", temp.resolve("game"));
        assertEquals(new VersionInfo("loader-test", "release", 17), installed.installation().version());
        assertEquals(1, installed.files().size());
        assertEquals(temp.resolve("game/mods/sodium.jar"), installed.files().get(0));
        assertArrayEquals(mod, Files.readAllBytes(installed.files().get(0)));
        Path library = temp.resolve("cache").resolve("libraries").resolve(artifactPath);
        assertArrayEquals(artifact, Files.readAllBytes(library));
    }

    @Test
    void installModpackRejectsPackWithoutMrpack() throws Exception {
        startServer();
        routes.put("/modrinth/project/pack/version", json(List.of(Map.of(
                "id", "P1", "version_number", "1.0", "version_type", "release",
                "game_versions", List.of("1.20.1"), "loaders", List.of(),
                "files", List.of(Map.of("filename", "pack.jar",
                        "url", base.resolve("files/pack.jar").toString(),
                        "primary", true))))));
        var launcher = modrinthLauncher(temp.resolve("cache"));
        IOException failure = assertThrows(IOException.class,
                () -> launcher.installModpack("pack", "1.20.1", temp.resolve("game")));
        assertTrue(failure.getMessage().contains("No .mrpack file of pack supports Minecraft 1.20.1"));
    }

    @Test
    void installModpackIgnoresUnknownDependency() throws Exception {
        startServer();
        serveVanilla();
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(),
                "dependencies", Map.of("minecraft", "test", "unknown-loader", "1.0"));
        byte[] pack = mrpackZip(new Gson().toJson(index), Map.of());
        file("/files/pack.mrpack", pack);
        var version = Map.of("id", "P1", "version_number", "1.0", "version_type", "release",
                "game_versions", List.of("test"), "loaders", List.of(),
                "files", List.of(Map.of("filename", "pack.mrpack",
                        "url", base.resolve("files/pack.mrpack").toString(),
                        "hashes", Map.of("sha1", sha1(pack)),
                        "size", pack.length, "primary", true)));
        routes.put("/modrinth/project/pack/version", json(List.of(version)));

        var launcher = modrinthLauncher(temp.resolve("cache"));
        ModpackInstallation installed = launcher.installModpack("pack", "test", temp.resolve("game"));
        assertEquals(new VersionInfo("test", "release", 17), installed.installation().version());
    }

    @Test
    void installModpackRejectsMultipleLoaderDependencies() throws Exception {
        startServer();
        serveVanilla();
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(),
                "dependencies", Map.of("minecraft", "test", "forge", "1.0", "quilt-loader", "0.1"));
        byte[] pack = mrpackZip(new Gson().toJson(index), Map.of());
        file("/files/pack.mrpack", pack);
        var version = Map.of("id", "P1", "version_number", "1.0", "version_type", "release",
                "game_versions", List.of("test"), "loaders", List.of(),
                "files", List.of(Map.of("filename", "pack.mrpack",
                        "url", base.resolve("files/pack.mrpack").toString(),
                        "hashes", Map.of("sha1", sha1(pack)),
                        "size", pack.length, "primary", true)));
        routes.put("/modrinth/project/pack/version", json(List.of(version)));

        var launcher = modrinthLauncher(temp.resolve("cache"));
        IOException failure = assertThrows(IOException.class,
                () -> launcher.installModpack("pack", "test", temp.resolve("game")));
        assertTrue(failure.getMessage().contains("more than one loader dependency"));
    }

    @Test
    void installModpackRejectsMinecraftVersionMismatch() throws Exception {
        startServer();
        serveVanilla();
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(),
                "dependencies", Map.of("minecraft", "1.20.1"));
        byte[] pack = mrpackZip(new Gson().toJson(index), Map.of());
        file("/files/pack.mrpack", pack);
        var version = Map.of("id", "P1", "version_number", "1.0", "version_type", "release",
                "game_versions", List.of("test"), "loaders", List.of(),
                "files", List.of(Map.of("filename", "pack.mrpack",
                        "url", base.resolve("files/pack.mrpack").toString(),
                        "hashes", Map.of("sha1", sha1(pack)),
                        "size", pack.length, "primary", true)));
        routes.put("/modrinth/project/pack/version", json(List.of(version)));

        var launcher = modrinthLauncher(temp.resolve("cache"));
        IOException failure = assertThrows(IOException.class,
                () -> launcher.installModpack("pack", "test", temp.resolve("game")));
        assertTrue(failure.getMessage().contains("requires Minecraft 1.20.1, requested test"));
    }

    @Test
    void installModrinthModpackCategoryDeploysPack() throws Exception {
        startServer();
        serveVanilla();
        byte[] mod = "sodium".getBytes(StandardCharsets.UTF_8);
        file("/files/sodium.jar", mod);
        var index = Map.of(
                "formatVersion", 1,
                "game", "minecraft",
                "versionId", "packid",
                "name", "Test Pack",
                "files", List.of(Map.of(
                        "path", "mods/sodium.jar",
                        "hashes", Map.of("sha1", sha1(mod), "sha512", sha512(mod)),
                        "downloads", List.of(base.resolve("files/sodium.jar").toString()),
                        "fileSize", (long) mod.length)),
                "dependencies", Map.of("minecraft", "test"));
        byte[] pack = mrpackZip(new Gson().toJson(index), Map.of());
        file("/files/pack.mrpack", pack);
        var version = Map.of("id", "P1", "version_number", "1.0", "version_type", "release",
                "game_versions", List.of("test"), "loaders", List.of(),
                "files", List.of(Map.of("filename", "pack.mrpack",
                        "url", base.resolve("files/pack.mrpack").toString(),
                        "hashes", Map.of("sha1", sha1(pack)),
                        "size", pack.length, "primary", true)));
        routes.put("/modrinth/project/pack/version", json(List.of(version)));

        var launcher = modrinthLauncher(temp.resolve("cache"));
        List<Path> installed = launcher.installModrinth("modpack", "pack", "test", temp.resolve("game"));
        assertEquals(1, installed.size());
        assertEquals(temp.resolve("game/mods/sodium.jar"), installed.get(0));
        assertArrayEquals(mod, Files.readAllBytes(installed.get(0)));
        assertTrue(Files.isRegularFile(temp.resolve("cache/modpacks/P1/pack.mrpack")));
    }

    @Test
    void loginMicrosoftSavesAccountThroughStubbedLogin() throws Exception {
        startServer();
        Path cache = temp.resolve("cache");
        var launcher = new MinecraftLauncher(cache, base.resolve("manifest"), base.resolve("objects/"),
                new Platform("linux", "6.12", "amd64"), endpoints(), base.resolve("optifine/"),
                base.resolve("adoptium/"), base.resolve("modrinth/"),
                base.resolve("curseforge/"), null);
        MicrosoftAccount account = new MicrosoftAccount(HttpClient.newHttpClient(), "client-id", "Player",
                "11111111-2222-3333-4444-555555555555", "access-token", "refresh-token", "xuid");
        Path customDirectory = temp.resolve("accounts");
        List<MicrosoftLoginProgress> progress = Collections.synchronizedList(new ArrayList<>());
        launcher.microsoftLogin = (clientId, listener) -> {
            assertEquals("client-id", clientId);
            listener.accept(new MicrosoftLoginProgress(MicrosoftLoginProgress.Stage.BROWSER_URL,
                    URI.create("https://example.com/authorize")));
            return account;
        };

        MicrosoftAccount loggedIn = launcher.loginMicrosoft("client-id", customDirectory, progress::add);
        assertSame(account, loggedIn);
        MicrosoftAccount loaded = MicrosoftAccount.load(customDirectory
                .resolve("11111111-2222-3333-4444-555555555555.json"));
        assertEquals(account.username(), loaded.username());
        assertEquals(account.uuid(), loaded.uuid());
        assertEquals(account.accessToken(), loaded.accessToken());
        assertEquals(account.refreshToken(), loaded.refreshToken());
        assertEquals(account.xuid(), loaded.xuid());

        launcher.loginMicrosoft("client-id", progress::add);
        assertTrue(Files.isRegularFile(
                cache.resolve("accounts/microsoft/11111111-2222-3333-4444-555555555555.json")));
    }

    private MinecraftLauncher curseforgeLauncher(Path cache) {
        return new MinecraftLauncher(cache, base.resolve("manifest"), base.resolve("objects/"),
                new Platform("linux", "6.12", "amd64"), endpoints(), base.resolve("optifine/"),
                base.resolve("adoptium/"), base.resolve("modrinth/"), base.resolve("curseforge/"), "test-key");
    }

    private MinecraftLauncher modrinthLauncher(Path cache) {
        return new MinecraftLauncher(cache, base.resolve("manifest"), base.resolve("objects/"),
                new Platform("linux", "6.12", "amd64"), endpoints(), base.resolve("optifine/"),
                base.resolve("adoptium/"), base.resolve("modrinth/"),
                base.resolve("curseforge/"), null);
    }

    public static class TinyClient {
        public static void main(String[] args) throws IOException {
            System.out.println("ARGS=" + java.util.Arrays.toString(args));
            String logging = System.getProperty("litemc.fixture.logging");
            if (logging != null) {
                System.out.println("LOGGING=" + Files.readString(Path.of(logging)));
                System.out.println("EXTRA=" + System.getProperty("litemc.fixture"));
            } else {
                Path natives = Path.of(System.getProperty("java.library.path"));
                System.out.println("NATIVE=" + Files.readString(natives.resolve("native.bin")));
                System.out.println("IGNORED=" + Files.exists(natives.resolve("META-INF/ignored")));
            }
        }
    }

    private static final class Fixture implements AutoCloseable {
        private static final Gson JSON = new Gson();
        private final HttpServer server;
        private final URI base;
        private final Map<String, byte[]> routes = new ConcurrentHashMap<>();

        Fixture(boolean legacy, String nativeEntry) throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            base = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
            String className = TinyClient.class.getName().replace('.', '/') + ".class";
            byte[] tinyClass;
            try (var input = TinyClient.class.getResourceAsStream("/" + className)) {
                tinyClass = input.readAllBytes();
            }
            var client = file("client", archive(Map.of(className, tinyClass)));
            var linux = file("library", archive(Map.of()));
            linux.put("path", "linux.jar");
            var windows = file("windows", archive(Map.of()));
            windows.put("path", "windows.jar");
            var libraries = new ArrayList<>(List.of(
                    Map.of("name", "fixture:linux:1", "downloads", Map.of("artifact", linux),
                            "rules", List.of(Map.of("action", "allow", "os", Map.of("name", "linux", "arch", "amd64")))),
                    Map.of("name", "fixture:windows:1", "downloads", Map.of("artifact", windows),
                            "rules", List.of(Map.of("action", "allow"),
                                    Map.of("action", "disallow", "os", Map.of("name", "linux", "version", "6\\..*"))))
            ));

            byte[] asset = bytes("fixture asset");
            String assetHash = sha1(asset);
            routes.put("/objects/" + assetHash.substring(0, 2) + "/" + assetHash, asset);
            var assetFields = Map.of("hash", assetHash, "size", asset.length);
            var index = file("index", json(Map.of("virtual", true, "map_to_resources", true,
                    "objects", Map.of("text/example.txt", assetFields, "text/alias.txt", assetFields))));
            index.put("id", "test");

            Map<String, Object> details = new HashMap<>(Map.of(
                    "id", "test", "type", "release", "mainClass", TinyClient.class.getName(),
                    "downloads", Map.of("client", client), "assetIndex", index, "libraries", libraries));
            if (legacy) {
                var nativeFile = file("native", archive(Map.of(nativeEntry, bytes("native contents"),
                        "META-INF/ignored", bytes("ignore"))));
                nativeFile.put("path", "native.zip");
                libraries.add(Map.of("name", "fixture:native:1",
                        "downloads", Map.of("classifiers", Map.of("natives-64", nativeFile)),
                        "natives", Map.of("linux", "natives-${arch}"),
                        "extract", Map.of("exclude", List.of("META-INF/"))));
                details.put("minecraftArguments", "${auth_player_name} ${auth_session}");
            } else {
                var log = file("logging", bytes("client logging configuration"));
                log.put("id", "fixture.xml");
                details.put("logging", Map.of("client", Map.of("argument", "-Dlitemc.fixture.logging=${path}", "file", log)));
                details.put("javaVersion", Map.of("majorVersion", 17));
                details.put("arguments", Map.of(
                        "jvm", List.of("-cp", "${classpath}"),
                        "game", List.of(feature("is_demo_user", "--demo"),
                                feature("has_custom_resolution", List.of("--width", "${resolution_width}",
                                        "--height", "${resolution_height}")), "--gameDir", "${game_directory}",
                                "${auth_player_name}", "${auth_uuid}", "${auth_access_token}", "${user_type}")));
            }

            var version = file("version", json(details));
            version.put("id", "test");
            version.put("type", "release");
            routes.put("/manifest", json(Map.of("latest", Map.of("release", "test", "snapshot", "test"),
                    "versions", List.of(version))));
            server.createContext("/", exchange -> {
                try (exchange) {
                    byte[] response = routes.get(exchange.getRequestURI().getPath());
                    if (response == null) {
                        exchange.sendResponseHeaders(404, -1);
                    } else {
                        exchange.sendResponseHeaders(200, response.length);
                        exchange.getResponseBody().write(response);
                    }
                }
            });
            server.start();
        }

        private static Map<String, Object> feature(String name, Object value) {
            return Map.of("rules", List.of(Map.of("action", "allow", "features", Map.of(name, true))), "value", value);
        }

        private static String sha1(byte[] data) throws Exception {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(data));
        }

        private static byte[] archive(Map<String, byte[]> files) throws IOException {
            var bytes = new ByteArrayOutputStream();
            try (var zip = new ZipOutputStream(bytes)) {
                for (var file : files.entrySet()) {
                    zip.putNextEntry(new ZipEntry(file.getKey()));
                    zip.write(file.getValue());
                    zip.closeEntry();
                }
            }
            return bytes.toByteArray();
        }

        private static byte[] json(Object object) {
            return bytes(JSON.toJson(object));
        }

        private static byte[] bytes(String value) {
            return value.getBytes(StandardCharsets.UTF_8);
        }

        MinecraftLauncher launcher(Path cache) {
            return new MinecraftLauncher(cache, base.resolve("manifest"), base.resolve("objects/"),
                    new Platform("linux", "6.12", "amd64"));
        }

        private Map<String, Object> file(String key, byte[] data) throws Exception {
            routes.put("/" + key, data);
            return new HashMap<>(Map.of("url", base.resolve(key).toString(),
                    "size", data.length, "sha1", sha1(data)));
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
