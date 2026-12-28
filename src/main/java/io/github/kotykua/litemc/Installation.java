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

import org.jetbrains.annotations.NotNull;

import static io.github.kotykua.litemc.Metadata.required;

/**
 * A Minecraft installation: version metadata, the game directory, and the
 * launch process arguments. After installation, the game can be started
 * with {@link #launch(LaunchOptions, String)} or
 * {@link #launch(LaunchOptions, MicrosoftAccount)}.
 */
public final class Installation {
    /**
     * Pattern for {@code ${name}} launch argument placeholders.
     */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}]+)}");
    /**
     * Nickname pattern: 1-16 printable ASCII characters without spaces.
     */
    private static final Pattern PLAYER_NAME = Pattern.compile("[!-~]{1,16}");
    /**
     * Offline access token value used for offline mode.
     */
    private static final String OFFLINE_ACCESS_TOKEN = "0";

    /**
     * The version info of the installed Minecraft version.
     */
    private final VersionInfo version;
    /**
     * The version metadata of the installed client.
     */
    private final Metadata.Client client;
    /**
     * The platform the client was installed for.
     */
    private final Platform platform;
    /**
     * The directory layout of the installation.
     */
    private final Layout layout;

    /**
     * Creates an installation from version metadata, platform info, and the
     * directory layout of the installation.
     *
     * @param version  the version metadata
     * @param client   the version metadata in structured form
     * @param platform the platform the version runs on
     * @param layout   the directory layout of the installation
     */
    Installation(VersionInfo version, Metadata.Client client, Platform platform, Layout layout) {
        this.version = version;
        this.client = client;
        this.platform = platform;
        this.layout = layout;
    }

    /**
     * Reads an argument element that must be a JSON string.
     *
     * @param element the argument element
     * @return the argument string
     * @throws IOException if the element is not a JSON string
     */
    private static String stringArgument(JsonElement element) throws IOException {
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new IOException("Minecraft argument must be a string");
        }
        return element.getAsString();
    }

    /**
     * Replaces the {@code ${name}} placeholders in the argument template
     * with the given values.
     *
     * @param template the argument template
     * @param values   the values to substitute
     * @return the expanded arguments
     * @throws IOException if a placeholder has no value
     */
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

    /**
     * Extracts the native archives of the installation into the given
     * natives directory, rejecting archive entries that escape it.
     *
     * @param archive the native archive to extract
     * @param natives the target directory
     * @throws IOException if extraction fails or an entry escapes the target
     */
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

    /**
     * Deletes all files and directories under the root. Deletion failures
     * are ignored.
     *
     * @param root the directory to clean
     */
    private static void cleanDirectory(Path root) {
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                @NotNull
                public FileVisitResult visitFile(@NotNull Path file, @NotNull BasicFileAttributes attributes) throws IOException {
                    Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                @NotNull
                public FileVisitResult postVisitDirectory(@NotNull Path directory, @NotNull IOException failure) throws IOException {
                    if (failure != null) {
                        throw failure;
                    }
                    Files.delete(directory);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {
        }
    }

    /**
     * The version this installation installs.
     *
     * @return the version metadata
     */
    public VersionInfo version() {
        return version;
    }

    /**
     * The game directory of the installation.
     *
     * @return the game directory
     */
    public Path gameDirectory() {
        return layout.gameDirectory();
    }

    /**
     * Launches the game with the given options, using the given player
     * name to synthesize offline-mode launch variables.
     *
     * @param options    the launch options
     * @param playerName the player name for offline mode
     * @return the started game process
     * @throws IOException if the launch arguments cannot be built, the Java
     *                     executable is missing or too old, or the process cannot start
     */
    public Process launch(LaunchOptions options, String playerName) throws IOException {
        Objects.requireNonNull(options, "options");
        if (!PLAYER_NAME.matcher(Objects.requireNonNull(playerName, "playerName")).matches()) {
            throw new IllegalArgumentException("Minecraft nickname must contain 1–16 printable ASCII characters without spaces");
        }
        return launch(options, offlineArguments(options, playerName));
    }

    /**
     * Launches the game with the given options, using the given account
     * to fill in the authentication launch variables.
     *
     * @param options the launch options
     * @param account the Microsoft account whose session is used
     * @return the started game process
     * @throws IOException if the launch arguments cannot be built, the Java
     *                     executable is missing or too old, or the process cannot start
     */
    public Process launch(LaunchOptions options, MicrosoftAccount account) throws IOException {
        Objects.requireNonNull(options, "options");
        return launch(options, microsoftArguments(options, Objects.requireNonNull(account, "account")));
    }

    /**
     * Builds and starts the game process from the given launch variables.
     * Native archives are extracted into a temporary natives directory,
     * which is used as the java.library.path and cleaned up when the process exits.
     *
     * @param options   the launch options
     * @param variables the launch variables (argument values, classpath, etc.)
     * @return the started game process
     * @throws IOException if the arguments cannot be built, the Java
     *                     executable is missing or too old, or the process cannot start
     */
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

    /**
     * Ensures the Java executable of the version is new enough.
     *
     * @param javaExecutable the Java executable
     * @throws IOException if the executable is missing or too old
     */
    private void requireJava(Path javaExecutable) throws IOException {
        int actual = JavaVersion.majorVersion(javaExecutable);
        if (actual < version.javaMajorVersion()) {
            throw new IOException("Java " + actual + " is too old for Minecraft " + version.id()
                    + ": requires Java " + version.javaMajorVersion());
        }
    }

    /**
     * Builds the game command line from the launch options, variable values,
     * and the natives directory. Handles both the modern structured
     * arguments and the legacy space-separated ones.
     *
     * @param options   the launch options
     * @param variables the launch variables
     * @param natives   the natives directory
     * @return the command line arguments
     * @throws IOException if the arguments cannot be resolved
     */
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

    /**
     * Builds the launch variables for offline mode: the offline player UUID
     * and standard offline launch values.
     *
     * @param options    the launch options
     * @param playerName the player name
     * @return the launch variables
     */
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

    /**
     * Builds the launch variables for Microsoft account mode.
     *
     * @param options the launch options
     * @param account the Microsoft account
     * @return the launch variables
     */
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

    /**
     * Builds the shared launch variables common to all authentication modes.
     *
     * @param options the launch options
     * @return the launch variables
     */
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

    /**
     * Resolves structured argument elements, applying platform rule
     * filtering and then substituting the launch variables.
     *
     * @param arguments the argument elements
     * @param features  feature flags to evaluate
     * @param variables the launch variables for placeholder substitution
     * @return the resolved argument strings
     * @throws IOException if an argument is invalid
     */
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

    /**
     * A native archive of the installation: the archive path and the entry
     * path prefixes to exclude.
     *
     * @param path     the archive file path
     * @param excluded archive entry path prefixes to exclude
     */
    record NativeArchive(Path path, List<String> excluded) {
    }

    /**
     * The directory layout of an installation.
     *
     * @param gameDirectory the game directory
     * @param libraries     the libraries directory
     * @param assets        the assets directory
     * @param gameAssets    the game assets directory
     * @param nativesRoot   the natives root directory
     * @param loggingFile   the log configuration file, or null
     * @param classpath     the classpath entries
     * @param natives       the native archives
     */
    record Layout(Path gameDirectory, Path libraries, Path assets, Path gameAssets, Path nativesRoot,
                  Path loggingFile, List<Path> classpath, List<NativeArchive> natives) {
    }
}
