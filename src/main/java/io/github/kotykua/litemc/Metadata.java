package io.github.kotykua.litemc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Reads and validates the JSON metadata used by Minecraft, and defines the
 * record types that model it: version manifests, version files, asset
 * indexes, libraries, and launch arguments.
 */
final class Metadata {
    /**
     * the shared JSON parser.
     */
    private static final Gson GSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();

    /**
     * Prevents instantiation.
     */
    private Metadata() {
    }

    /**
     * Reads and parses a JSON metadata file.
     *
     * @param file   the file to read
     * @param format the target type
     * @param <T>    the target type
     * @return the parsed value
     * @throws IOException if the file cannot be read or the JSON is invalid
     */
    static <T> T read(Path file, Class<T> format) throws IOException {
        return parse(Files.readString(file), format, file.toString());
    }

    /**
     * Parses a JSON metadata document into the given type.
     *
     * @param json        the JSON text
     * @param format      the target type
     * @param description a human-readable description used in error messages
     * @param <T>         the target type
     * @return the parsed value
     * @throws IOException if the JSON is invalid or parses to null
     */
    static <T> T parse(String json, Class<T> format, String description) throws IOException {
        try {
            return required(GSON.fromJson(json, format), description);
        } catch (JsonParseException exception) {
            throw new IOException("Invalid Minecraft metadata: " + description, exception);
        }
    }

    /**
     * Parses a JSON element into a {@link RuleArgument}.
     *
     * @param value the JSON element
     * @return the parsed rule argument
     */
    static RuleArgument ruleArgument(JsonElement value) {
        return GSON.fromJson(value, RuleArgument.class);
    }

    /**
     * Checks that a required metadata value is present.
     *
     * @param value the value
     * @param field a human-readable description used in the error message
     * @param <T>   the value type
     * @return the value
     * @throws IOException if the value is null
     */
    static <T> T required(T value, String field) throws IOException {
        if (value == null) {
            throw new IOException("Minecraft metadata is missing " + field);
        }
        return value;
    }

    /**
     * The Mojang version manifest.
     *
     * @param latest   the latest release and snapshot IDs
     * @param versions all known version entries
     */
    record Manifest(Latest latest, List<Entry> versions) {
    }

    /**
     * The latest version IDs from the version manifest.
     *
     * @param release  the ID of the latest release version
     * @param snapshot the ID of the latest snapshot version
     */
    record Latest(String release, String snapshot) {
    }

    /**
     * A version entry in the manifest.
     *
     * @param id   version ID
     * @param type version type (e.g. {@code release}, {@code snapshot})
     * @param url  URL of the version metadata JSON
     * @param sha1 SHA-1 checksum of the version metadata JSON
     */
    record Entry(String id, String type, String url, String sha1) {
    }

    /**
     * Full version metadata (the version JSON file).
     *
     * @param id                 version ID
     * @param type               version type (e.g. {@code release}, {@code snapshot})
     * @param mainClass          the main class to launch
     * @param downloads          downloadable files of the version, keyed by side (e.g. {@code client})
     * @param assetIndex         the asset index reference
     * @param libraries          the libraries of the version
     * @param logging            logging configurations keyed by side
     * @param javaVersion        the required Java version
     * @param arguments          structured JVM and game arguments (modern versions)
     * @param minecraftArguments legacy space-separated game arguments
     * @param inheritsFrom       the parent version ID for non-standalone versions
     */
    record Client(String id, String type, String mainClass, Map<String, FileEntry> downloads, AssetIndex assetIndex,
                  List<Library> libraries, Map<String, Logging> logging, JavaVersion javaVersion,
                  Arguments arguments, String minecraftArguments, String inheritsFrom) {
    }

    /**
     * The Java version required by a Minecraft version.
     *
     * @param majorVersion the required Java major version
     */
    record JavaVersion(int majorVersion) {
    }

    /**
     * A downloadable file.
     *
     * @param url  download URL
     * @param path path of the file relative to its target directory
     * @param sha1 SHA-1 checksum of the file
     * @param size size of the file in bytes
     * @param id   an identifier (e.g. the log configuration ID)
     */
    record FileEntry(String url, String path, String sha1, Long size, String id) {
    }

    /**
     * A reference to the asset index of a version.
     *
     * @param id   the asset index ID
     * @param url  URL of the asset index JSON
     * @param sha1 SHA-1 checksum of the asset index JSON
     * @param size size of the asset index JSON in bytes
     */
    record AssetIndex(String id, String url, String sha1, Long size) {
    }

    /**
     * A parsed asset index.
     *
     * @param objects          the assets, keyed by their virtual path
     * @param virtual          whether assets must be mirrored into a virtual directory
     * @param map_to_resources whether assets must be mirrored into a resources directory
     */
    record Assets(Map<String, Asset> objects, boolean virtual, boolean map_to_resources) {
    }

    /**
     * A single asset from the asset index.
     *
     * @param hash SHA-1 hash of the asset, also its storage path
     * @param size size of the asset in bytes
     */
    record Asset(String hash, Long size) {
    }

    /**
     * A library of a Minecraft version.
     *
     * @param name      the Maven coordinate of the library
     * @param downloads explicit download entries for the library files
     * @param rules     platform rules that decide whether the library applies
     * @param natives   native classifiers keyed by platform name
     * @param extract   options for extracting native archives
     * @param url       the Maven repository base URL (for libraries without explicit downloads)
     * @param sha1      expected SHA-1 checksum (for libraries without explicit downloads)
     * @param size      expected size in bytes (for libraries without explicit downloads)
     */
    record Library(String name, LibraryDownloads downloads, List<Rule> rules,
                   Map<String, String> natives, Extraction extract, String url, String sha1, Long size) {
    }

    /**
     * Explicit download entries of a library.
     *
     * @param artifact    the main artifact
     * @param classifiers native classifier artifacts keyed by classifier name
     */
    record LibraryDownloads(FileEntry artifact, Map<String, FileEntry> classifiers) {
    }

    /**
     * Extraction options for native archives.
     *
     * @param exclude archive entry prefixes to skip
     */
    record Extraction(List<String> exclude) {
    }

    /**
     * A logging configuration of a version.
     *
     * @param argument the JVM argument template (may contain a {@code ${path}} placeholder)
     * @param file     the log configuration file to download
     */
    record Logging(String argument, FileEntry file) {
    }

    /**
     * Structured launch arguments of a version.
     *
     * @param jvm  JVM arguments
     * @param game game arguments
     */
    record Arguments(List<JsonElement> jvm, List<JsonElement> game) {
    }

    /**
     * A conditional argument: a value that applies only when its rules allow it.
     *
     * @param rules the rules that gate the argument
     * @param value the argument value (a string or an array of strings)
     */
    record RuleArgument(List<Rule> rules, JsonElement value) {
    }

    /**
     * A platform rule from Minecraft metadata.
     *
     * @param action   {@code allow} or {@code disallow}
     * @param os       the OS condition
     * @param features the feature flag conditions
     */
    record Rule(String action, OperatingSystem os, Map<String, Boolean> features) {
    }

    /**
     * An OS condition of a rule.
     *
     * @param name    OS name (e.g. {@code windows}, {@code osx}, {@code linux})
     * @param version OS version pattern
     * @param arch    architecture pattern
     */
    record OperatingSystem(String name, String version, String arch) {
    }
}
