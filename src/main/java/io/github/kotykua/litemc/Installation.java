package io.github.kotykua.litemc;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;

import static io.github.kotykua.litemc.Metadata.required;

/** A prepared vanilla client and the game directory in which it runs. */
public final class Installation {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}]+)}");
    private static final Pattern PLAYER_NAME = Pattern.compile("[!-~]{1,16}");
    private static final String OFFLINE_ACCESS_TOKEN = "0";

    private final VersionInfo version;
    private final Metadata.Client client;
    private final Platform platform;
    private final Layout layout;

    Installation(VersionInfo version, Metadata.Client client, Platform platform, Layout layout) {
        this.version = version;
        this.client = client;
        this.platform = platform;
        this.layout = layout;
    }

    public VersionInfo version() {
        return version;
    }

    public Path gameDirectory() {
        return layout.gameDirectory();
    }

    /**
     * Starts the game with a local nickname of 1–16 printable ASCII characters, excluding spaces.
     * Standard error is merged into the process input stream, which callers should drain while the game runs.
     */
    public Process launch(LaunchOptions options, String playerName) throws IOException {
        Objects.requireNonNull(options, "options");
        if (!PLAYER_NAME.matcher(Objects.requireNonNull(playerName, "playerName")).matches()) {
            throw new IllegalArgumentException("Minecraft nickname must contain 1–16 printable ASCII characters without spaces");
        }
        return launch(options, offlineArguments(options, playerName));
    }

    /**
     * Starts the game with an online Microsoft account.
     * Standard error is merged into the process input stream, which callers should drain while the game runs.
     */
    public Process launch(LaunchOptions options, MicrosoftAccount account) throws IOException {
        Objects.requireNonNull(options, "options");
        return launch(options, microsoftArguments(options, Objects.requireNonNull(account, "account")));
    }

    private Process launch(LaunchOptions options, Map<String, String> variables) throws IOException {
        if (!Files.isRegularFile(options.javaExecutable()) || !Files.isExecutable(options.javaExecutable())) {
            throw new IOException("Java executable is missing or cannot run: " + options.javaExecutable());
        }
        requireJava(options.javaExecutable());

        Path nativesRoot = layout.nativesRoot();
        Files.createDirectories(nativesRoot);
        try (var children = Files.list(nativesRoot)) {
            for (Path child : children.toList()) {
                String name = child.getFileName().toString();
                if (Files.isDirectory(child) && (name.startsWith("run-") || name.startsWith("natives-"))) {
                    // Тимчасові директорії від попередніх сесій, які не завершилися нормально (SIGKILL, збиття живлення).
                    cleanDirectory(child);
                }
            }
        }
        Path natives = Files.createTempDirectory(layout.nativesRoot(), "run-");
        boolean started = false;
        try {
            List<String> command = command(options, variables, natives);
            for (NativeArchive archive : layout.natives()) {
                extract(archive, natives);
            }
            Process game = new ProcessBuilder(command)
                    .directory(layout.gameDirectory().toFile())
                    .redirectErrorStream(true)
                    .start();
            started = true;
            game.onExit().thenRun(() -> cleanDirectory(natives));
            return game;
        } finally {
            if (!started) {
                cleanDirectory(natives);
            }
        }
    }

    private void requireJava(Path javaExecutable) throws IOException {
        int actual = JavaVersion.majorVersion(javaExecutable);
        if (actual < version.javaMajorVersion()) {
            throw new IOException("Java " + actual + " is too old for Minecraft " + version.id()
                    + ": requires Java " + version.javaMajorVersion());
        }
    }

    private List<String> command(LaunchOptions options, Map<String, String> variables, Path natives) throws IOException {
        Map<String, Boolean> features = Map.of("has_custom_resolution", options.resolution() != null);

        List<String> command = new ArrayList<>();
        command.add(options.javaExecutable().toString());
        command.add("-Xmx" + options.maxMemoryMiB() + "M");
        command.addAll(options.extraJvmArguments());

        List<String> gameArguments = new ArrayList<>();
        boolean legacyJvm = client.arguments() == null || client.arguments().jvm() == null;
        if (legacyJvm) {
            command.add("-Djava.library.path=" + natives);
            command.add("-cp");
            command.add(variables.get("classpath"));
        } else {
            command.addAll(resolve(client.arguments().jvm(), features, variables));
        }
        if (client.minecraftArguments() == null) {
            var arguments = required(client.arguments(), "game arguments");
            gameArguments.addAll(resolve(required(arguments.game(), "game arguments"), features, variables));
        } else {
            String legacy = client.minecraftArguments().strip();
            if (!legacy.isEmpty()) {
                gameArguments.addAll(substitute(List.of(legacy.split("\\s+")), variables));
            }
        }
        if (options.resolution() != null && (legacyJvm || client.minecraftArguments() != null)) {
            gameArguments.addAll(List.of("--width", variables.get("resolution_width"),
                    "--height", variables.get("resolution_height")));
        }

        if (layout.loggingFile() != null) {
            command.addAll(substitute(List.of(client.logging().get("client").argument()),
                    Map.of("path", layout.loggingFile().toString())));
        }
        command.add(client.mainClass());
        command.addAll(gameArguments);
        return List.copyOf(command);
    }

    private Map<String, String> offlineArguments(LaunchOptions options, String playerName) {
        var uuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + playerName).getBytes(StandardCharsets.UTF_8));
        String profileId = uuid.toString().replace("-", "");
        Map<String, String> values = sharedArguments(options);
        values.put("auth_player_name", playerName);
        values.put("auth_uuid", profileId);
        values.put("auth_access_token", OFFLINE_ACCESS_TOKEN);
        values.put("auth_session", "token:" + OFFLINE_ACCESS_TOKEN + ":" + profileId);
        values.put("clientid", "");
        values.put("auth_xuid", "");
        values.put("user_type", "legacy");
        values.put("user_properties", "{}");
        return values;
    }

    private Map<String, String> microsoftArguments(LaunchOptions options, MicrosoftAccount account) {
        String uuid = account.uuid().replace("-", "");
        Map<String, String> values = sharedArguments(options);
        values.put("auth_player_name", account.username());
        values.put("auth_uuid", uuid);
        values.put("auth_access_token", account.accessToken());
        values.put("auth_session", "token:" + account.accessToken() + ":" + uuid);
        values.put("clientid", "");
        values.put("auth_xuid", account.xuid());
        values.put("user_type", "msa");
        values.put("user_properties", "{}");
        return values;
    }

    private Map<String, String> sharedArguments(LaunchOptions options) {
        Map<String, String> values = new HashMap<>();
        values.put("version_name", version.id());
        values.put("version_type", version.type());
        values.put("game_directory", layout.gameDirectory().toString());
        values.put("assets_root", layout.assets().toString());
        values.put("assets_index_name", client.assetIndex().id());
        values.put("game_assets", layout.gameAssets().toString());
        values.put("library_directory", layout.libraries().toString());
        values.put("launcher_name", "LiteMC");
        values.put("launcher_version", "1.0");
        values.put("classpath_separator", File.pathSeparator);
        values.put("classpath", String.join(File.pathSeparator, layout.classpath().stream().map(Path::toString).toList()));
        if (options.resolution() != null) {
            values.put("resolution_width", Integer.toString(options.resolution().width()));
            values.put("resolution_height", Integer.toString(options.resolution().height()));
        }
        return values;
    }

    private List<String> resolve(List<JsonElement> arguments, Map<String, Boolean> features, Map<String, String> variables)
            throws IOException {
        List<String> selected = new ArrayList<>();
        try {
            for (JsonElement argument : arguments) {
                if (argument.isJsonObject()) {
                    Metadata.RuleArgument conditional = Metadata.ruleArgument(argument);
                    if (platform.allows(conditional.rules(), features)) {
                        JsonElement value = required(conditional.value(), "argument value");
                        if (value.isJsonArray()) {
                            for (JsonElement member : value.getAsJsonArray()) {
                                selected.add(stringArgument(member));
                            }
                        } else {
                            selected.add(stringArgument(value));
                        }
                    }
                } else {
                    selected.add(stringArgument(argument));
                }
            }
        } catch (JsonParseException exception) {
            throw new IOException("Invalid arguments for Minecraft " + version.id(), exception);
        }
        return substitute(selected, variables);
    }

    private static String stringArgument(JsonElement element) throws IOException {
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new IOException("Minecraft argument must be a string");
        }
        return element.getAsString();
    }

    private static List<String> substitute(List<String> template, Map<String, String> values) throws IOException {
        List<String> result = new ArrayList<>(template.size());
        for (String argument : template) {
            var matcher = PLACEHOLDER.matcher(argument);
            StringBuilder expanded = new StringBuilder();
            while (matcher.find()) {
                String value = values.get(matcher.group(1));
                if (value == null) {
                    throw new IOException("Unsupported Minecraft argument: " + matcher.group(1));
                }
                matcher.appendReplacement(expanded, Matcher.quoteReplacement(value));
            }
            result.add(matcher.appendTail(expanded).toString());
        }
        return result;
    }

    private static void extract(NativeArchive archive, Path natives) throws IOException {
        Path normalizedNatives = natives.toAbsolutePath().normalize();
        try (var zip = new ZipInputStream(Files.newInputStream(archive.path()))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String name = entry.getName();
                if (!entry.isDirectory() && archive.excluded().stream().noneMatch(name::startsWith)) {
                    Path target = ArtifactStore.resolve(normalizedNatives, name).toAbsolutePath().normalize();
                    if (!target.startsWith(normalizedNatives)) {
                        throw new IOException("Invalid zip entry path: " + name);
                    }
                    Files.createDirectories(target.getParent());
                    Files.copy(zip, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void cleanDirectory(Path root) {
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                    Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path directory, IOException failure) throws IOException {
                    if (failure != null) {
                        throw failure;
                    }
                    Files.delete(directory);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {
            // Cleanup is best-effort after the game exits.
        }
    }

    record NativeArchive(Path path, List<String> excluded) {}
    record Layout(Path gameDirectory, Path libraries, Path assets, Path gameAssets, Path nativesRoot,
                  Path loggingFile, List<Path> classpath, List<NativeArchive> natives) {}
}
