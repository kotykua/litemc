package io.github.kotykua.litemc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class InstallationLaunchTest {
    @TempDir
    Path temp;

    private Path fakeJava(String name) throws IOException {
        Path script = temp.resolve(name);
        Path argsFile = temp.resolve(name + ".args");
        String content = "#!/bin/sh\nprintf '%s\\n' \"$@\" > '" + argsFile + "'\n";
        Files.writeString(script, content, StandardCharsets.UTF_8);
        assertTrue(script.toFile().setExecutable(true));
        return script;
    }

    private Installation installation(Metadata.Client client, Path loggingFile, List<Installation.NativeArchive> natives) throws IOException {
        Path game = Files.createDirectories(temp.resolve("game"));
        Path libraries = Files.createDirectories(temp.resolve("libraries"));
        Path assets = Files.createDirectories(temp.resolve("assets"));
        var layout = new Installation.Layout(game, libraries, assets, assets, temp.resolve("natives"),
                loggingFile, List.of(libraries.resolve("game.jar")), natives);
        return new Installation(new VersionInfo(client.id(), client.type(), 17), client, new Platform("linux", "6", "amd64"), layout);
    }

    private static Metadata.Client legacyClient(String minecraftArguments) throws IOException {
        return Metadata.parse("""
                {"id":"v","type":"release","mainClass":"Main",
                 "assetIndex":{"id":"idx","url":"https://example.invalid/i","sha1":"0000000000000000000000000000000000000000","size":1},
                 "minecraftArguments":%s}
                """.formatted(new com.google.gson.JsonPrimitive(minecraftArguments)), Metadata.Client.class, "test");
    }

    private static Metadata.Client modernClient(String gameArgumentsJson) throws IOException {
        return Metadata.parse("""
                {"id":"v","type":"release","mainClass":"Main",
                 "assetIndex":{"id":"idx","url":"https://example.invalid/i","sha1":"0000000000000000000000000000000000000000","size":1},
                 "arguments":{"jvm":["-cp","${classpath}"],"game":%s}}
                """.formatted(gameArgumentsJson), Metadata.Client.class, "test");
    }

    @Test
    void rejectsMissingOrNonExecutableJavaExecutable() throws Exception {
        Installation installed = installation(legacyClient("--demo"), null, List.of());
        var options = new LaunchOptions(temp.resolve("missing-java"), 256);
        assertTrue(assertThrows(IOException.class, () -> installed.launch(options, "Player"))
                .getMessage().contains("Java executable is missing or cannot run"));

        Path notExecutable = Files.writeString(temp.resolve("plain-java"), "#!/bin/sh\n");
        var notRunnable = new LaunchOptions(notExecutable, 256);
        assertThrows(IOException.class, () -> installed.launch(notRunnable, "Player"));
    }

    @Test
    void legacyClientWithResolutionAddsWidthAndHeight() throws Exception {
        Path java = fakeJava("java-legacy");
        Installation installed = installation(legacyClient("${auth_player_name} --demo"), null, List.of());
        var options = new LaunchOptions(java, 256, new LaunchOptions.Resolution(800, 600), List.of());
        Process process = installed.launch(options, "Player");
        assertTrue(process.waitFor(10, TimeUnit.SECONDS));
        assertEquals(0, process.exitValue());
        String args = Files.readString(temp.resolve("java-legacy.args"));
        assertTrue(args.contains("Main\n"), args);
        assertTrue(args.contains("Player\n"), args);
        assertTrue(args.contains("--width\n800\n--height\n600\n"), args);
    }

    @Test
    void modernClientSupportsSingleStringRuleArgument() throws Exception {
        Path java = fakeJava("java-modern");
        Metadata.Client client = modernClient("""
                [{"rules":[{"action":"allow"}],"value":"--enabled"},{"rules":[{"action":"disallow"}],"value":["--disabled"]}]
                """);
        Installation installed = installation(client, null, List.of());
        Process process = installed.launch(new LaunchOptions(java, 256), "Player");
        assertTrue(process.waitFor(10, TimeUnit.SECONDS));
        String args = Files.readString(temp.resolve("java-modern.args"));
        assertTrue(args.contains("--enabled\n"), args);
        assertFalse(args.contains("--disabled"), args);
    }

    @Test
    void malformedRuleArgumentsAreReportedAsIoException() throws Exception {
        Path java = fakeJava("java-bad-rule");
        Metadata.Client client = modernClient("""
                [{"rules":"not-an-array","value":"--bad"}]
                """);
        Installation installed = installation(client, null, List.of());
        IOException failure = assertThrows(IOException.class, () -> installed.launch(new LaunchOptions(java, 256), "Player"));
        assertTrue(failure.getMessage().contains("Invalid arguments for Minecraft v"), failure.getMessage());
    }

    @Test
    void nonStringArgumentsAndUnknownPlaceholdersAreRejected() throws Exception {
        Path java = fakeJava("java-invalid");
        Installation numeric = installation(modernClient("[42]"), null, List.of());
        assertTrue(assertThrows(IOException.class, () -> numeric.launch(new LaunchOptions(java, 256), "Player"))
                .getMessage().contains("Minecraft argument must be a string"));

        Installation placeholder = installation(legacyClient("${unknown_placeholder}"), null, List.of());
        assertTrue(assertThrows(IOException.class, () -> placeholder.launch(new LaunchOptions(java, 256), "Player"))
                .getMessage().contains("Unsupported Minecraft argument: unknown_placeholder"));
    }
}
