package io.github.kotykua.litemc;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class LauncherTest {
    @TempDir
    Path temp;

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

    private static Path javaExecutable() {
        String name = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        return Path.of(System.getProperty("java.home"), "bin", name);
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
    }
}
