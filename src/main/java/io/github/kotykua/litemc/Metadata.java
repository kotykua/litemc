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

final class Metadata {
    private static final Gson GSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();

    private Metadata() {
    }

    static <T> T read(Path file, Class<T> format) throws IOException {
        return parse(Files.readString(file), format, file.toString());
    }

    static <T> T parse(String json, Class<T> format, String description) throws IOException {
        try {
            return required(GSON.fromJson(json, format), description);
        } catch (JsonParseException exception) {
            throw new IOException("Invalid Minecraft metadata: " + description, exception);
        }
    }

    static RuleArgument ruleArgument(JsonElement value) {
        return GSON.fromJson(value, RuleArgument.class);
    }

    static <T> T required(T value, String field) throws IOException {
        if (value == null) {
            throw new IOException("Minecraft metadata is missing " + field);
        }
        return value;
    }

    record Manifest(Latest latest, List<Entry> versions) {
    }

    record Latest(String release, String snapshot) {
    }

    record Entry(String id, String type, String url, String sha1) {
    }

    record Client(String id, String type, String mainClass, Map<String, FileEntry> downloads, AssetIndex assetIndex,
                  List<Library> libraries, Map<String, Logging> logging, JavaVersion javaVersion,
                  Arguments arguments, String minecraftArguments, String inheritsFrom) {
    }

    record JavaVersion(int majorVersion) {
    }

    record FileEntry(String url, String path, String sha1, Long size, String id) {
    }

    record AssetIndex(String id, String url, String sha1, Long size) {
    }

    record Assets(Map<String, Asset> objects, boolean virtual, boolean map_to_resources) {
    }

    record Asset(String hash, Long size) {
    }

    record Library(String name, LibraryDownloads downloads, List<Rule> rules,
                   Map<String, String> natives, Extraction extract, String url, String sha1, Long size) {
    }

    record LibraryDownloads(FileEntry artifact, Map<String, FileEntry> classifiers) {
    }

    record Extraction(List<String> exclude) {
    }

    record Logging(String argument, FileEntry file) {
    }

    record Arguments(List<JsonElement> jvm, List<JsonElement> game) {
    }

    record RuleArgument(List<Rule> rules, JsonElement value) {
    }

    record Rule(String action, OperatingSystem os, Map<String, Boolean> features) {
    }

    record OperatingSystem(String name, String version, String arch) {
    }
}
