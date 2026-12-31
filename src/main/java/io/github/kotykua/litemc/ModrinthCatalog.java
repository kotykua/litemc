package io.github.kotykua.litemc;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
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
    /**
     * The Modrinth API endpoint.
     */
    static final URI API = URI.create("https://api.modrinth.com/v2/");
    /**
     * Supported Modrinth content categories.
     */
    static final Set<String> CATEGORIES = Set.of("mod", "resourcepack", "datapack", "shader", "modpack");
    /**
     * Hosts that modpack file downloads may come from.
     */
    static final Set<String> DOWNLOAD_HOSTS =
            Set.of("cdn.modrinth.com", "github.com", "raw.githubusercontent.com", "gitlab.com");
    /**
     * How many modpack downloads run in parallel.
     */
    private static final int PARALLEL_DOWNLOADS = 16;
    /**
     * Maximum size of the modpack index JSON.
     */
    private static final int MAX_INDEX_BYTES = 1024 * 1024;
    /**
     * Maximum number of override entries in a modpack archive.
     */
    private static final int MAX_OVERRIDE_FILES = 10_000;
    /**
     * Maximum total size of extracted override files.
     */
    private static final long MAX_OVERRIDE_BYTES = 256L * 1024 * 1024;
    /**
     * the artifact store used for downloads.
     */
    private final ArtifactStore store;
    /**
     * the Modrinth API base URI.
     */
    private final URI apiEndpoint;

    /**
     * Creates a catalog that talks to a Modrinth API endpoint.
     *
     * @param store       the artifact store used for HTTP requests
     * @param apiEndpoint the API endpoint
     */
    ModrinthCatalog(ArtifactStore store, URI apiEndpoint) {
        this.store = store;
        this.apiEndpoint = Objects.requireNonNull(apiEndpoint, "apiEndpoint");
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
     * Builds the downloadable file list of a Modrinth version entry.
     *
     * @param entry the version entry
     * @return the files of the entry
     * @throws IOException if a file entry is invalid
     */
    private static List<ModrinthFile> filesOf(VersionJson entry) throws IOException {
        List<ModrinthFile> files = new ArrayList<>();
        if (entry.files() != null) {
            for (FileJson file : entry.files()) {
                if (file == null || file.filename() == null || file.url() == null) {
                    throw new IOException("Invalid Modrinth file entry");
                }
                files.add(new ModrinthFile(file.filename(), file.url(),
                        file.hashes() == null ? null : file.hashes().sha1(),
                        file.hashes() == null ? null : file.hashes().sha512(), file.size(), file.primary()));
            }
        }
        return files;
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
                throw new IOException("Modpack pack is missing modrinth.index.json");
            }
            MrpackIndex index;
            try (var input = zip.getInputStream(entry)) {
                byte[] data = input.readNBytes(MAX_INDEX_BYTES + 1);
                if (data.length > MAX_INDEX_BYTES) {
                    throw new IOException("Modpack index is too large");
                }
                index = Metadata.parse(new String(data, StandardCharsets.UTF_8),
                        MrpackIndex.class, "modrinth.index.json");
            }
            return requireIndex(index);
        }
    }

    /**
     * Validates a modpack index: format version, target game, file entry
     * checksums and download URLs, file paths and sizes, and the
     * minecraft dependency. Unknown dependency IDs are ignored, not
     * rejected, so packs built for future loaders keep installing.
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
        if (index.dependencies().get("minecraft") == null) {
            throw new IOException("Modpack index is missing its minecraft dependency");
        }
        var paths = new HashSet<String>();
        for (MrpackFile file : index.files()) {
            if (file == null || file.path() == null || file.path().isEmpty()) {
                throw new IOException("Modpack file entry has no path");
            }
            ArtifactStore.requirePath(file.path());
            if (!paths.add(file.path())) {
                throw new IOException("Duplicate modpack file path: " + file.path());
            }
            if (file.hashes() == null
                    || file.hashes().sha1() == null || file.hashes().sha512() == null) {
                throw new IOException("Modpack file entry is missing its hashes: " + file.path());
            }
            if (!file.hashes().sha1().matches("[0-9a-fA-F]{40}")
                    || !file.hashes().sha512().matches("[0-9a-fA-F]{128}")) {
                throw new IOException("Invalid modpack file checksum for " + file.path());
            }
            if (file.fileSize() == null || file.fileSize() < 0) {
                throw new IOException("Invalid modpack file size: " + file.path());
            }
            if (neededOnClient(file, true) && file.downloads().isEmpty()) {
                throw new IOException("Modpack file has no download URL: " + file.path());
            }
            for (String url : file.downloads()) {
                requireDownloadHost(url);
            }
        }
        return index;
    }

    /**
     * Checks that a modpack download URL is an HTTPS URL on a known content
     * host. Loopback hosts (127.0.0.1 and localhost) are allowed, matching
     * the artifact store rules.
     *
     * @param url the download URL
     * @throws IOException if the URL host is not allowed
     */
    static void requireDownloadHost(String url) throws IOException {
        requireDownloadHost(url, DOWNLOAD_HOSTS);
    }

    /**
     * Checks that a download URL is an HTTPS URL on a known content host.
     * Loopback hosts (127.0.0.1 and localhost) are allowed, matching
     * the artifact store rules.
     *
     * @param url   the download URL
     * @param hosts the allowed content hosts
     * @throws IOException if the URL host is not allowed
     */
    static void requireDownloadHost(String url, Set<String> hosts) throws IOException {
        URI uri;
        try {
            uri = URI.create(Metadata.required(url, "download URL"));
        } catch (IllegalArgumentException exception) {
            throw new IOException("Invalid download URL", exception);
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) && isNotLoopback(uri)) {
            throw new IOException("Download URL must use HTTPS: " + url);
        }
        String host = uri.getHost();
        if (host == null || (isNotLoopback(uri) && !hosts.contains(host.toLowerCase(Locale.ROOT)))) {
            throw new IOException("Download host is not allowed: " + url);
        }
    }

    /**
     * Checks whether the host is anything other than a loopback address
     * (127.0.0.1 or localhost). The dotted form is parsed as a real IPv4
     * address so that {@code 127.evil.com} is not mistaken for loopback.
     *
     * @param uri the URL
     * @return whether the host is not a loopback address
     */
    private static boolean isNotLoopback(URI uri) {
        String host = uri.getHost();
        if ("localhost".equals(host) || "127.0.0.1".equals(host)) {
            return false;
        }
        if (host == null || !host.startsWith("127.")) {
            return true;
        }
        String[] octets = host.split("\\.");
        if (octets.length != 4) {
            return true;
        }
        for (String octet : octets) {
            if (octet.isEmpty() || octet.length() > 3) {
                return true;
            }
            for (int i = 0; i < octet.length(); i++) {
                char c = octet.charAt(i);
                if (c < '0' || c > '9') {
                    return true;
                }
            }
            if (Integer.parseInt(octet) > 255) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks whether a modpack file is needed on the client.
     *
     * @param file                 the modpack file
     * @param includeOptionalFiles whether optional files are installed
     * @return true if the file must be installed
     */
    private static boolean neededOnClient(MrpackFile file, boolean includeOptionalFiles) {
        String client = file.env() == null ? null : file.env().client();
        if ("unsupported".equals(client)) {
            return false;
        }
        return includeOptionalFiles || !"optional".equals(client);
    }

    /**
     * Checks a downloaded temp file against the SHA-512 of the modpack
     * file entry.
     *
     * @param file  the downloaded temp file
     * @param entry the modpack file entry with the expected checksum
     * @throws IOException if the checksum does not match
     */
    private static void verifySha512(Path file, MrpackFile entry) throws IOException {
        if (!ArtifactStore.hash(file, "SHA-512").equalsIgnoreCase(entry.hashes().sha512())) {
            throw new IOException("SHA-512 mismatch for " + file);
        }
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
                if (count > MAX_OVERRIDE_FILES) {
                    throw new IOException("Modpack overrides contain too many files");
                }
            }
        }
        return count;
    }

    /**
     * Copies the contents of the overrides and client-overrides directories
     * into the game directory, client overrides last so they win conflicts.
     *
     * @param zip       the pack archive
     * @param directory the game directory root
     * @param installed the list to append the copied files to
     * @param listener  notified with progress for each copied file
     * @param completed the number of files processed before the overrides
     * @param total     the total number of files to process
     * @throws IOException if an override entry cannot be read
     */
    private static void applyOverrides(ZipFile zip, Path directory, List<Path> installed,
                                       Consumer<InstallProgress> listener, int completed, int total)
            throws IOException {
        int next = completed;
        long remaining = MAX_OVERRIDE_BYTES;
        for (String prefix : List.of("overrides", "client-overrides")) {
            String entryPrefix = prefix + "/";
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!entry.isDirectory() && name.startsWith(entryPrefix)) {
                    next++;
                    String relative = name.substring(entryPrefix.length());
                    Path target = ArtifactStore.resolve(directory, relative);
                    target = checkInsideDirectory(target, directory);
                    // writing through a leaf symlink would escape the game directory — replace it
                    if (Files.isSymbolicLink(target)) {
                        Files.deleteIfExists(target);
                    }
                    try (var input = zip.getInputStream(entry);
                         var output = Files.newOutputStream(target)) {
                        byte[] buffer = new byte[32 * 1024];
                        int read;
                        while ((read = input.read(buffer)) != -1) {
                            if (read > remaining) {
                                throw new IOException("Modpack overrides exceed their size limit");
                            }
                            remaining -= read;
                            output.write(buffer, 0, read);
                        }
                    }
                    installed.add(target);
                    listener.accept(new InstallProgress(next, total, target, false));
                }
            }
        }
    }

    /**
     * Checks that the target stays inside the game directory root and
     * creates its parent directories. Returns the validated, normalized
     * target path that is safe to write to.
     *
     * @param target    the target path
     * @param directory the game directory root
     * @return the normalized target path, guaranteed to stay under the root
     * @throws IOException if the target escapes the directory
     */
    private static Path checkInsideDirectory(Path target, Path directory) throws IOException {
        Path base = directory.toAbsolutePath().normalize();
        Path normalized = target.toAbsolutePath().normalize();
        if (!normalized.startsWith(base)) {
            throw new IOException("Modpack file escapes the game directory: " + target);
        }
        Path parent = normalized.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        return normalized;
    }

    /**
     * Lists Modrinth projects of the given category.
     *
     * @param category the category
     * @return the projects
     * @throws IOException          if the search request fails
     * @throws InterruptedException if the thread is interrupted
     */
    List<ModrinthProject> projects(String category) throws IOException, InterruptedException {
        return projects(category, null);
    }

    /**
     * Lists Modrinth projects of the given category, optionally filtering by
     * a search query matched against project titles and slugs.
     *
     * @param category the category
     * @param query    the optional search query, or null to list all projects
     * @return the projects
     * @throws IOException          if the search request fails
     * @throws InterruptedException if the thread is interrupted
     */
    List<ModrinthProject> projects(String category, String query)
            throws IOException, InterruptedException {
        requireCategory(category);
        var url = new StringBuilder(apiEndpoint + "search?limit=64&facets="
                + URLEncoder.encode("[[" + "\"project_type:" + category + "\"" + "]]", StandardCharsets.UTF_8));
        if (query != null && !query.isBlank()) {
            url.append("&q=").append(URLEncoder.encode(query, StandardCharsets.UTF_8));
        }
        URI searchUrl = URI.create(url.toString());
        String json = store.readText(searchUrl);
        SearchResult result = Metadata.parse(json, SearchResult.class, searchUrl.toString());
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
     * @param projectSlug      the project slug
     * @param minecraftVersion the Minecraft version
     * @return the matching versions
     * @throws IOException          if the versions request fails
     * @throws InterruptedException if the thread is interrupted
     */
    List<ModrinthVersion> versions(String projectSlug, String minecraftVersion)
            throws IOException, InterruptedException {
        Objects.requireNonNull(projectSlug, "projectSlug");
        Objects.requireNonNull(minecraftVersion, "minecraftVersion");
        String filter = "[" + "\"" + minecraftVersion + "\"" + "]";
        URI url = URI.create(apiEndpoint + "project/" + projectSlug + "/version?game_versions="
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
            versions.add(new ModrinthVersion(entry.id(), entry.version_number(), entry.version_type(),
                    gameVersions, entry.loaders() == null ? List.of() : entry.loaders(),
                    List.copyOf(filesOf(entry))));
        }
        return List.copyOf(versions);
    }

    /**
     * Downloads all files of a version into the game directory category folder
     * and reports progress.
     *
     * @param category      the category
     * @param version       the version to download
     * @param gameDirectory the game directory
     * @param listener      notified with progress for each downloaded file
     * @return the downloaded file paths
     * @throws IOException          if a download fails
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
     * Installs a Modrinth modpack (.mrpack) into the game directory: reads
     * the pack index from the archive, downloads and verifies every file it
     * lists, and applies the pack overrides. Files marked unsupported on
     * the client are skipped; optional files are installed by default.
     *
     * @param pack                 the .mrpack archive
     * @param gameDirectory        the game directory to install into
     * @param listener             notified with progress for each processed file
     * @param includeOptionalFiles whether optional files are installed
     * @return the installed file paths
     * @throws IOException          if the pack is invalid or a file cannot be verified
     * @throws InterruptedException if the thread is interrupted
     */
    List<Path> installMrpack(Path pack, Path gameDirectory, Consumer<InstallProgress> listener,
                             boolean includeOptionalFiles)
            throws IOException, InterruptedException {
        Objects.requireNonNull(pack, "pack");
        Objects.requireNonNull(gameDirectory, "gameDirectory");
        Objects.requireNonNull(listener, "listener");
        MrpackIndex index = indexOf(pack);
        return installFiles(index, pack, gameDirectory, listener, includeOptionalFiles);
    }

    /**
     * Installs a Modrinth modpack (.mrpack) into the game directory: reads
     * the pack index from the archive, downloads and verifies every file it
     * lists, and applies the pack overrides.
     *
     * @param pack          the .mrpack archive
     * @param gameDirectory the game directory to install into
     * @param listener      notified with progress for each processed file
     * @return the installed file paths
     * @throws IOException          if the pack is invalid or a file cannot be verified
     * @throws InterruptedException if the thread is interrupted
     */
    List<Path> installMrpack(Path pack, Path gameDirectory, Consumer<InstallProgress> listener)
            throws IOException, InterruptedException {
        return installMrpack(pack, gameDirectory, listener, true);
    }

    /**
     * Downloads the files of a modpack index in parallel and applies the
     * pack overrides on top of them.
     *
     * @param index                the pack index
     * @param pack                 the .mrpack archive the index and overrides come from
     * @param gameDirectory        the game directory to install into
     * @param listener             notified with progress for each processed file
     * @param includeOptionalFiles whether optional files are installed
     * @return the installed file paths
     * @throws IOException          if a download or an override fails
     * @throws InterruptedException if the thread is interrupted
     */
    List<Path> installFiles(MrpackIndex index, Path pack, Path gameDirectory,
                            Consumer<InstallProgress> listener, boolean includeOptionalFiles)
            throws IOException, InterruptedException {
        Objects.requireNonNull(gameDirectory, "gameDirectory");
        Objects.requireNonNull(listener, "listener");
        var files = new ArrayList<MrpackFile>();
        for (MrpackFile file : index.files()) {
            if (neededOnClient(file, includeOptionalFiles)) {
                Path target = ArtifactStore.resolve(gameDirectory, file.path());
                checkInsideDirectory(target, gameDirectory);
                files.add(file);
            }
        }
        Files.createDirectories(gameDirectory);
        try (var zip = new ZipFile(pack.toFile())) {
            int total = files.size() + countOverrides(zip);
            var installed = new ArrayList<Path>();
            fetchAll(files, gameDirectory, installed, listener, total);
            applyOverrides(zip, gameDirectory, installed, listener, files.size(), total);
            return List.copyOf(new TreeSet<>(installed));
        }
    }

    /**
     * Fetches the modpack files in parallel, verifying the SHA-512 of each
     * one on the completing thread, trying every download mirror.
     *
     * @param files         the modpack files to install
     * @param gameDirectory the directory targets are resolved against
     * @param installed     the list to append the installed paths to
     * @param listener      notified with progress for each installed file
     * @param total         the total number of files the installation processes
     * @throws IOException          if a download or verification fails
     * @throws InterruptedException if the thread is interrupted
     */
    private void fetchAll(List<MrpackFile> files, Path gameDirectory, List<Path> installed,
                          Consumer<InstallProgress> listener, int total)
            throws IOException, InterruptedException {
        var executor = Executors.newFixedThreadPool(PARALLEL_DOWNLOADS);
        try {
            var completed = new ExecutorCompletionService<FetchResult>(executor);
            for (MrpackFile file : files) {
                completed.submit(() -> fetchFile(file, gameDirectory));
            }
            for (int i = 1; i <= files.size(); i++) {
                FetchResult result = completed.take().get();
                installed.add(result.target());
                listener.accept(new InstallProgress(i, total, result.target(), result.downloaded()));
            }
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof IOException failure) {
                throw failure;
            }
            if (cause instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                throw (InterruptedException) cause;
            }
            throw new IOException("Failed to download modpack files", cause);
        } finally {
            executor.shutdownNow();
        }
    }

    /**
     * Fetches one modpack file, trying each download URL in order until
     * one downloads and verifies.
     *
     * @param file          the modpack file
     * @param gameDirectory the directory targets are resolved against
     * @return the result of the fetch
     * @throws IOException          if no download URL works
     * @throws InterruptedException if the thread is interrupted
     */
    private FetchResult fetchFile(MrpackFile file, Path gameDirectory)
            throws IOException, InterruptedException {
        Path target = ArtifactStore.resolve(gameDirectory, file.path());
        IOException failure = null;
        for (String url : file.downloads()) {
            ArtifactStore.Download download = ArtifactStore.download(target, url,
                    file.hashes().sha1(), file.fileSize());
            try {
                if (!ArtifactStore.matches(target, download)) {
                    store.fetch(download, (tempFile, response) -> verifySha512(tempFile, file));
                    return new FetchResult(file, target, true);
                }
                if (!ArtifactStore.hash(target, "SHA-512").equalsIgnoreCase(file.hashes().sha512())) {
                    Files.deleteIfExists(target);
                    store.fetch(download, (tempFile, response) -> verifySha512(tempFile, file));
                    return new FetchResult(file, target, true);
                }
                return new FetchResult(file, target, false);
            } catch (IOException exception) {
                failure = exception;
            }
        }
        throw failure == null ? new IOException("No download URL for " + target) : failure;
    }

    /**
     * The result of fetching one modpack file.
     *
     * @param file       the modpack file the download belongs to
     * @param target     the installed target path
     * @param downloaded whether the file was downloaded (true) or already present (false)
     */
    private record FetchResult(MrpackFile file, Path target, boolean downloaded) {
    }

    /**
     * A Modrinth project from the search response.
     *
     * @param project_id   the project ID
     * @param project_type the project type
     * @param slug         the project slug
     * @param title        the project title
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
     * A Modrinth version from the version listing response.
     *
     * @param id             the version ID
     * @param version_number the version number
     * @param version_type   the version type
     * @param game_versions  the game versions it supports
     * @param loaders        the loaders it is for
     * @param files          its downloadable files
     */
    record VersionJson(String id, String version_number, String version_type,
                       List<String> game_versions, List<String> loaders, List<FileJson> files) {
    }

    /**
     * A Modrinth version file from the version listing response.
     *
     * @param filename the file name
     * @param url      the download URL
     * @param hashes   the hashes of the file
     * @param size     the file size in bytes
     * @param primary  whether this is the primary file
     */
    record FileJson(String filename, String url, HashesJson hashes, Long size, boolean primary) {
    }

    /**
     * The hashes of a Modrinth file.
     *
     * @param sha1   the SHA-1 hash
     * @param sha512 the SHA-512 hash
     */
    record HashesJson(String sha1, String sha512) {
    }

}
