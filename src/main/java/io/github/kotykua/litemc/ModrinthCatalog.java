package io.github.kotykua.litemc;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Accesses Modrinth: listing projects, listing versions, and downloading
 * version files into a game directory.
 */
final class ModrinthCatalog {
    /** The Modrinth API endpoint. */
    static final URI API = URI.create("https://api.modrinth.com/v2/");
    /** Supported Modrinth content categories. */
    static final Set<String> CATEGORIES = Set.of("mod", "resourcepack", "datapack", "shader", "modpack");
    /** How many modpack downloads run in parallel. */
    private static final int PARALLEL_DOWNLOADS = 16;
    /** Dependency IDs a modpack index may declare. */
    static final Set<String> DEPENDENCY_KEYS =
            Set.of("minecraft", "forge", "neoforge", "fabric-loader", "quilt-loader");
    /** Hosts that modpack file downloads may come from. */
    static final Set<String> DOWNLOAD_HOSTS =
            Set.of("cdn.modrinth.com", "github.com", "raw.githubusercontent.com", "gitlab.com");

    private final ArtifactStore store;
    private final URI api;

    /**
     * Creates a catalog that talks to a Modrinth API endpoint.
     *
     * @param store the artifact store used for HTTP requests
     * @param api the API endpoint
     */
    ModrinthCatalog(ArtifactStore store, URI api) {
        this.store = store;
        this.api = Objects.requireNonNull(api, "api");
    }

    /**
     * Checks that a category is supported and returns it.
     *
     * @param category the category
     * @return the validated category
     * @throws IllegalArgumentException if the category is unknown
     */
    static String requireCategory(String category) {
        if (category == null || !CATEGORIES.contains(category)) {
            throw new IllegalArgumentException("Unknown Modrinth category: " + category);
        }
        return category;
    }

    /**
     * Returns the game directory subfolder for a category.
     *
     * @param category the category
     * @return the subfolder name
     */
    static String contentDirectory(String category) {
        return switch (requireCategory(category)) {
            case "mod" -> "mods";
            case "resourcepack" -> "resourcepacks";
            case "datapack" -> "datapacks";
            case "shader" -> "shaderpacks";
            default -> "modpacks";
        };
    }

    /**
     * Lists Modrinth projects of the given category.
     *
     * @param category the category
     * @return the projects
     * @throws IOException if the search request fails
     * @throws InterruptedException if the thread is interrupted
     */
    List<ModrinthProject> projects(String category) throws IOException, InterruptedException {
        requireCategory(category);
        URI url = URI.create(api.toString() + "search?limit=64&facets="
                + URLEncoder.encode("[[" + "\"project_type:" + category + "\"" + "]]", StandardCharsets.UTF_8));
        String json = store.readText(url);
        SearchResult result = Metadata.parse(json, SearchResult.class, url.toString());
        if (result.hits() == null) {
            throw new IOException("Modrinth search returned no projects");
        }
        var projects = new ArrayList<ModrinthProject>(result.hits().size());
        for (ProjectJson hit : result.hits()) {
            if (hit == null || hit.project_id() == null || hit.project_type() == null
                    || hit.slug() == null || hit.title() == null) {
                throw new IOException("Invalid Modrinth project entry");
            }
            projects.add(new ModrinthProject(hit.project_id(), hit.slug(), hit.title(), hit.project_type()));
        }
        return List.copyOf(projects);
    }

    /**
     * Lists versions of a Modrinth project that support the given game version.
     *
     * @param projectSlug the project slug
     * @param minecraftVersion the Minecraft version
     * @return the matching versions
     * @throws IOException if the versions request fails
     * @throws InterruptedException if the thread is interrupted
     */
    List<ModrinthVersion> versions(String projectSlug, String minecraftVersion)
            throws IOException, InterruptedException {
        Objects.requireNonNull(projectSlug, "projectSlug");
        Objects.requireNonNull(minecraftVersion, "minecraftVersion");
        String filter = "[" + "\"" + minecraftVersion + "\"" + "]";
        URI url = URI.create(api.toString() + "project/" + projectSlug + "/version?game_versions="
                + URLEncoder.encode(filter, StandardCharsets.UTF_8));
        String json = store.readText(url);
        VersionJson[] entries = Metadata.parse(json, VersionJson[].class, url.toString());
        var versions = new ArrayList<ModrinthVersion>(entries.length);
        for (VersionJson entry : entries) {
            if (entry == null || entry.id() == null || entry.version_number() == null
                    || entry.version_type() == null) {
                throw new IOException("Invalid Modrinth version entry");
            }
            List<String> gameVersions = entry.game_versions() == null ? List.of() : entry.game_versions();
            if (!gameVersions.contains(minecraftVersion)) {
                continue;
            }
            List<ModrinthFile> files = new ArrayList<>();
            if (entry.files() != null) {
                for (FileJson file : entry.files()) {
                    if (file == null || file.filename() == null || file.url() == null) {
                        throw new IOException("Invalid Modrinth file entry");
                    }
                    files.add(new ModrinthFile(file.filename(), file.url(),
                            file.hashes() == null ? null : file.hashes().sha1(), file.size(), file.primary()));
                }
            }
            versions.add(new ModrinthVersion(entry.id(), entry.version_number(), entry.version_type(),
                    gameVersions, entry.loaders() == null ? List.of() : entry.loaders(), List.copyOf(files)));
        }
        return List.copyOf(versions);
    }

    /**
     * Downloads all files of a version into the game directory category folder
     * and reports progress.
     *
     * @param category the category
     * @param version the version to download
     * @param gameDirectory the game directory
     * @param listener notified with progress for each downloaded file
     * @return the downloaded file paths
     * @throws IOException if a download fails
     * @throws InterruptedException if the thread is interrupted
     */
    List<Path> install(String category, ModrinthVersion version, Path gameDirectory,
                       Consumer<InstallProgress> listener) throws IOException, InterruptedException {
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(listener, "listener");
        List<ModrinthFile> files = version.files();
        if (files.isEmpty()) {
            return List.of();
        }
        Path contentRoot = ArtifactStore.resolve(gameDirectory, contentDirectory(category));
        int total = files.size();
        var targets = new ArrayList<Path>(total);
        for (int i = 1; i <= total; i++) {
            ModrinthFile file = files.get(i - 1);
            Path target = ArtifactStore.resolve(contentRoot, file.filename());
            ArtifactStore.Download download = file.sha1() == null
                    ? ArtifactStore.artifact(target, file.url(), null, file.size())
                    : ArtifactStore.download(target, file.url(), file.sha1(), file.size());
            boolean downloaded = store.ensure(download);
            targets.add(target);
            listener.accept(new InstallProgress(i, total, target, downloaded));
        }
        return List.copyOf(targets);
    }

    /**
     * Reads and validates the modpack index of a .mrpack archive.
     *
     * @param pack the .mrpack archive
     * @return the validated pack index
     * @throws IOException if the archive has no index or the index is invalid
     */
    static MrpackIndex indexOf(Path pack) throws IOException {
        try (var zip = new ZipFile(pack.toFile())) {
            ZipEntry entry = zip.getEntry("modrinth.index.json");
            if (entry == null) {
                throw new IOException("Modrinth pack is missing modrinth.index.json");
            }
            MrpackIndex index;
            try (var input = zip.getInputStream(entry)) {
                index = Metadata.parse(new String(input.readAllBytes(), StandardCharsets.UTF_8),
                        MrpackIndex.class, "modrinth.index.json");
            }
            return requireIndex(index);
        }
    }

    /**
     * Validates a modpack index: format version, target game, file entry
     * checksums and download URLs, and dependency IDs.
     *
     * @param index the index to validate
     * @return the validated index
     * @throws IOException if the index does not follow the .mrpack format
     */
    static MrpackIndex requireIndex(MrpackIndex index) throws IOException {
        if (index == null || index.formatVersion() != 1) {
            throw new IOException("Unsupported modpack format version: "
                    + (index == null ? null : index.formatVersion()));
        }
        if (!"minecraft".equals(index.game())) {
            throw new IOException("Unsupported modpack game: " + index.game());
        }
        if (index.versionId() == null || index.name() == null
                || index.files() == null || index.dependencies() == null) {
            throw new IOException("Modpack index is missing its version ID, name, files, or dependencies");
        }
        for (MrpackFile file : index.files()) {
            if (file == null || file.hashes() == null
                    || file.hashes().sha1() == null || file.hashes().sha512() == null) {
                throw new IOException("Modpack file entry is missing its hashes: "
                        + (file == null ? null : file.path()));
            }
            if (!file.hashes().sha1().matches("[0-9a-fA-F]{40}")
                    || !file.hashes().sha512().matches("[0-9a-fA-F]{128}")) {
                throw new IOException("Invalid modpack file checksum for " + file.path());
            }
            if (needsOnClient(file) && file.downloads().isEmpty()) {
                throw new IOException("Modpack file has no download URL: " + file.path());
            }
            for (String url : file.downloads()) {
                requireDownloadHost(url);
            }
        }
        for (String key : index.dependencies().keySet()) {
            if (!DEPENDENCY_KEYS.contains(key)) {
                throw new IOException("Unknown modpack dependency: " + key);
            }
        }
        return index;
    }

    /**
     * Checks that a modpack download URL comes from a known content host.
     * Loopback hosts are allowed, matching the artifact store rules.
     *
     * @param url the download URL
     * @throws IOException if the URL host is not allowed
     */
    static void requireDownloadHost(String url) throws IOException {
        URI uri;
        try {
            uri = URI.create(Metadata.required(url, "download URL"));
        } catch (IllegalArgumentException exception) {
            throw new IOException("Invalid modpack download URL", exception);
        }
        String host = uri.getHost();
        boolean loopback = "127.0.0.1".equals(host) || "localhost".equals(host)
                || (host != null && host.startsWith("127."));
        if (host == null || !loopback && !DOWNLOAD_HOSTS.contains(host)) {
            throw new IOException("Modpack download host is not allowed: " + url);
        }
    }

    /**
     * Installs a Modrinth modpack (.mrpack) into the game directory: reads
     * the pack index from the archive, downloads and verifies every file it
     * lists, and applies the pack overrides. Files marked unsupported on the
     * client are skipped.
     *
     * @param pack the .mrpack archive
     * @param gameDirectory the game directory to install into
     * @param listener notified with progress for each processed file
     * @return the installed file paths
     * @throws IOException if the pack is invalid or a file cannot be verified
     * @throws InterruptedException if the thread is interrupted
     */
    List<Path> installMrpack(Path pack, Path gameDirectory, Consumer<InstallProgress> listener)
            throws IOException, InterruptedException {
        Objects.requireNonNull(pack, "pack");
        Objects.requireNonNull(gameDirectory, "gameDirectory");
        Objects.requireNonNull(listener, "listener");
        MrpackIndex index = indexOf(pack);
        return installFiles(index, pack, gameDirectory, listener);
    }

    /**
     * Downloads the files of a modpack index in parallel and applies the
     * pack overrides on top of them.
     *
     * @param index the pack index
     * @param pack the .mrpack archive the index and overrides come from
     * @param gameDirectory the game directory to install into
     * @param listener notified with progress for each processed file
     * @return the installed file paths
     * @throws IOException if a download or an override fails
     * @throws InterruptedException if the thread is interrupted
     */
    List<Path> installFiles(MrpackIndex index, Path pack, Path gameDirectory,
                            Consumer<InstallProgress> listener) throws IOException, InterruptedException {
        Objects.requireNonNull(gameDirectory, "gameDirectory");
        Objects.requireNonNull(listener, "listener");
        var files = new ArrayList<MrpackFile>();
        var downloads = new ArrayList<ArtifactStore.Download>();
        for (MrpackFile file : index.files()) {
            if (!needsOnClient(file)) {
                continue;
            }
            Path target = ArtifactStore.resolve(gameDirectory, file.path());
            downloads.add(ArtifactStore.download(target, file.downloads().get(0),
                    file.hashes().sha1(), file.fileSize()));
            files.add(file);
        }
        Files.createDirectories(gameDirectory);
        try (var zip = new ZipFile(pack.toFile())) {
            int total = downloads.size() + countOverrides(zip);
            var installed = new ArrayList<Path>(total);
            fetchAll(files, downloads, installed, listener, total);
            applyOverrides(zip, gameDirectory, installed, listener, downloads.size(), total);
            return List.copyOf(installed);
        }
    }

    /**
     * Checks whether a modpack file is needed on the client.
     *
     * @param file the modpack file
     * @return true unless the file is explicitly unsupported on the client
     */
    private static boolean needsOnClient(MrpackFile file) {
        return file != null && (file.env() == null || !"unsupported".equals(file.env().client()));
    }

    /**
     * Downloads all modpack files in parallel, verifying the SHA-512 of each
     * one on the completing thread and reporting progress in completion order.
     *
     * @param files the modpack files, aligned with the downloads
     * @param downloads the downloads to run
     * @param installed the list to append the installed paths to
     * @param listener notified with progress for each downloaded file
     * @param total the total number of files the installation processes
     * @throws IOException if a download fails
     * @throws InterruptedException if the thread is interrupted
     */
    private void fetchAll(List<MrpackFile> files, List<ArtifactStore.Download> downloads,
                          List<Path> installed, Consumer<InstallProgress> listener, int total)
            throws IOException, InterruptedException {
        var executor = Executors.newFixedThreadPool(PARALLEL_DOWNLOADS);
        try {
            var completed = new ExecutorCompletionService<FetchResult>(executor);
            for (int i = 0; i < downloads.size(); i++) {
                MrpackFile file = files.get(i);
                ArtifactStore.Download download = downloads.get(i);
                completed.submit(() -> new FetchResult(file, download, store.ensure(download)));
            }
            for (int i = 1; i <= downloads.size(); i++) {
                FetchResult result = completed.take().get();
                verifySha512(result);
                installed.add(result.download().target());
                listener.accept(new InstallProgress(i, total, result.download().target(), result.downloaded()));
            }
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof IOException failure) {
                throw failure;
            }
            throw new IOException("Failed to download modpack files", cause);
        } finally {
            executor.shutdownNow();
        }
    }

    /**
     * Checks a downloaded modpack file against its SHA-512. A mismatch
     * removes the file so that a retry re-downloads it.
     *
     * @param result the completed download with its modpack file
     * @throws IOException if the checksum does not match
     */
    private static void verifySha512(FetchResult result) throws IOException {
        Path target = result.download().target();
        if (ArtifactStore.hash(target, "SHA-512").equalsIgnoreCase(result.file().hashes().sha512())) {
            return;
        }
        Files.deleteIfExists(target);
        throw new IOException("SHA-512 mismatch for " + target);
    }

    /**
     * Counts the files in the overrides and client-overrides directories.
     *
     * @param zip the pack archive
     * @return the number of override files
     * @throws IOException if the archive cannot be read
     */
    private static int countOverrides(ZipFile zip) throws IOException {
        int count = 0;
        var entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            String name = entry.getName();
            if (!entry.isDirectory() && (name.startsWith("overrides/") || name.startsWith("client-overrides/"))) {
                count++;
            }
        }
        return count;
    }

    /**
     * Copies the contents of the overrides and client-overrides directories
     * into the game directory, client overrides last so they win conflicts.
     *
     * @param zip the pack archive
     * @param directory the game directory root
     * @param installed the list to append the copied files to
     * @param listener notified with progress for each copied file
     * @param completed the number of files processed before the overrides
     * @param total the total number of files to process
     * @throws IOException if an override entry cannot be read
     */
    private static void applyOverrides(ZipFile zip, Path directory, List<Path> installed,
                                       Consumer<InstallProgress> listener, int completed, int total)
            throws IOException {
        int next = completed;
        for (String prefix : List.of("overrides", "client-overrides")) {
            String entryPrefix = prefix + "/";
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!entry.isDirectory() && name.startsWith(entryPrefix)) {
                    next++;
                    Path target = ArtifactStore.resolve(directory, name.substring(entryPrefix.length()));
                    Files.createDirectories(target.getParent());
                    try (var input = zip.getInputStream(entry)) {
                        Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                    installed.add(target);
                    listener.accept(new InstallProgress(next, total, target, false));
                }
            }
        }
    }

    /**
     * The result of fetching one modpack file.
     *
     * @param file the modpack file the download belongs to
     * @param download the download that ran
     * @param downloaded whether the file was downloaded (true) or already present (false)
     */
    private record FetchResult(MrpackFile file, ArtifactStore.Download download, boolean downloaded) {
    }

    /**
     * A Modrinth project from the search response.
     *
     * @param project_id the project ID
     * @param project_type the project type
     * @param slug the project slug
     * @param title the project title
     */
    record ProjectJson(String project_id, String project_type, String slug, String title) {
    }

    /**
     * The search result response.
     *
     * @param hits the found projects
     */
    record SearchResult(List<ProjectJson> hits) {
    }

    /**
     * A Modrinth version from the versions response.
     *
     * @param id the version ID
     * @param version_number the version number
     * @param version_type the version type
     * @param game_versions the game versions it supports
     * @param loaders the loaders it is for
     * @param files its downloadable files
     */
    record VersionJson(String id, String version_number, String version_type,
                       List<String> game_versions, List<String> loaders, List<FileJson> files) {
    }

    /**
     * A Modrinth version file from the versions response.
     *
     * @param filename the file name
     * @param url the download URL
     * @param hashes the hashes of the file
     * @param size the file size in bytes
     * @param primary whether this is the primary file
     */
    record FileJson(String filename, String url, HashesJson hashes, Long size, boolean primary) {
    }

    /**
     * The hashes of a Modrinth file.
     *
     * @param sha1 the SHA-1 hash
     */
    record HashesJson(String sha1) {
    }

}
