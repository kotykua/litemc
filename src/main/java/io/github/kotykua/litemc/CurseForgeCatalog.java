package io.github.kotykua.litemc;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Accesses CurseForge: listing projects, listing version files, and
 * downloading files into a game directory. The CurseForge API key is only
 * ever sent to api.curseforge.com; file downloads never carry it.
 */
final class CurseForgeCatalog {
    /**
     * The CurseForge API v1 endpoint.
     */
    static final URI API = URI.create("https://api.curseforge.com/v1/");
    /**
     * The CurseForge game ID of Minecraft: Java Edition.
     */
    static final int GAME_ID = 432;
    /**
     * Supported CurseForge project classes.
     */
    static final Set<String> CLASSES = Set.of("mod", "modpack", "resourcepack", "shader", "world", "datapack");
    /**
     * CurseForge class IDs of the supported classes.
     */
    static final Map<String, Integer> CLASS_IDS = Map.of(
            "mod", 6,
            "modpack", 4471,
            "resourcepack", 12,
            "shader", 6552,
            "world", 17,
            "datapack", 6945);
    /**
     * Hosts CurseForge file downloads may come from. Loopback hosts are allowed as well.
     */
    static final Set<String> DOWNLOAD_HOSTS = Set.of(
            "cdn.modrinth.com", "github.com", "raw.githubusercontent.com", "gitlab.com",
            "media.forgecdn.net", "mediafilez.forgecdn.net", "edge.forgecdn.net",
            "curseforge.com", "www.curseforge.com");
    /**
     * How many results a single search or files page returns.
     */
    private static final int PAGE_SIZE = 50;

    /**
     * the artifact store used for downloads.
     */
    private final ArtifactStore store;
    /**
     * the CurseForge API base URI.
     */
    private final URI apiEndpoint;
    /**
     * the CurseForge API key, or null when unauthenticated.
     */
    private final String apiKey;

    /**
     * Creates a catalog that talks to a CurseForge API endpoint.
     *
     * @param store       the artifact store used for HTTP requests
     * @param apiEndpoint the API endpoint
     * @param apiKey      the CurseForge API key
     */
    CurseForgeCatalog(ArtifactStore store, URI apiEndpoint, String apiKey) {
        this.store = Objects.requireNonNull(store, "store");
        this.apiEndpoint = Objects.requireNonNull(apiEndpoint, "apiEndpoint");
        this.apiKey = apiKey;
    }

    /**
     * Checks that a class is supported and returns it.
     *
     * @param category the class
     * @return the validated class
     * @throws IllegalArgumentException if the class is unknown
     */
    static String requireCategory(String category) {
        if (category == null || !CLASSES.contains(category)) {
            throw new IllegalArgumentException("Unknown CurseForge class: " + category);
        }
        return category;
    }

    /**
     * Returns the game directory subfolder for a class.
     *
     * @param category the class
     * @return the subfolder name
     */
    static String contentDirectory(String category) {
        return switch (requireCategory(category)) {
            case "mod" -> "mods";
            case "modpack" -> "modpacks";
            case "resourcepack" -> "resourcepacks";
            case "shader" -> "shaderpacks";
            case "world" -> "worlds";
            default -> "datapacks";
        };
    }

    /**
     * Builds a {@link ArtifactStore.Download} for a file: SHA-1 when the API
     * provides it, MD5 when only MD5 is available, or checksum-less when the
     * file has no hashes at all. The CurseForge API never provides SHA-512.
     *
     * @param target where the file is stored
     * @param url    the download URL
     * @param file   the file to download
     * @return the download description
     * @throws IOException if the URL or checksum is invalid
     */
    private static ArtifactStore.Download download(Path target, String url, CurseForgeFile file)
            throws IOException {
        if (file.sha1() != null) {
            return ArtifactStore.download(target, url, file.sha1(), file.size());
        }
        if (file.md5() != null) {
            return ArtifactStore.artifact(target, url, file.md5(), file.size());
        }
        return ArtifactStore.artifact(target, url, null, file.size());
    }

    /**
     * Extracts SHA-1 and MD5 from a CurseForge hash list. The API reports
     * hashes as integers: {@code 1} is SHA-1, {@code 2} is MD5.
     *
     * @param hashes the file hashes, or null
     * @return {@code {sha1, md5}}, either entry may be null
     */
    private static String[] checksums(List<HashJson> hashes) {
        String sha1 = null;
        String md5 = null;
        if (hashes != null) {
            for (HashJson hash : hashes) {
                if (hash == null) {
                    continue;
                }
                switch (hash.algo()) {
                    case 1 -> sha1 = hash.value();
                    case 2 -> md5 = hash.value();
                }
            }
        }
        return new String[]{sha1, md5};
    }

    /**
     * Maps the CurseForge release type integer to its string form:
     * {@code 1} to {@code release}, {@code 2} to {@code beta}, {@code 3}
     * to {@code alpha}.
     *
     * @param releaseType the release type from the API
     * @return the string form, or null for unknown values
     */
    private static String releaseType(Integer releaseType) {
        return switch (releaseType == null ? 0 : releaseType) {
            case 1 -> "release";
            case 2 -> "beta";
            case 3 -> "alpha";
            default -> null;
        };
    }

    /**
     * Lists CurseForge projects of the given class, optionally filtering by
     * a search query matched against project names and slugs.
     *
     * @param category the class
     * @param query    the optional search query, or null to list all projects
     * @return the projects
     * @throws IOException          if the search request fails
     * @throws InterruptedException if the thread is interrupted
     */
    List<CurseForgeProject> projects(String category, String query)
            throws IOException, InterruptedException {
        requireCategory(category);
        List<ModJson> mods = searchAll(CLASS_IDS.get(category), null, query);
        var projects = new ArrayList<CurseForgeProject>(mods.size());
        for (ModJson mod : mods) {
            if (mod == null || mod.name() == null || mod.slug() == null) {
                throw new IOException("Invalid CurseForge project entry");
            }
            projects.add(new CurseForgeProject(String.valueOf(mod.id()), mod.name(), mod.slug(),
                    mod.gameId(), mod.classId()));
        }
        return List.copyOf(projects);
    }

    /**
     * Lists CurseForge projects of the given class.
     *
     * @param category the class
     * @return the projects
     * @throws IOException          if the search request fails
     * @throws InterruptedException if the thread is interrupted
     */
    List<CurseForgeProject> projects(String category) throws IOException, InterruptedException {
        return projects(category, null);
    }

    /**
     * Lists files of a CurseForge project that support the given game version.
     * Files with no declared game versions (e.g. modpack contents) are kept.
     * Server packs and unavailable files are skipped.
     *
     * @param category         the class of the project
     * @param projectSlug      the project slug
     * @param minecraftVersion the Minecraft version
     * @return the matching files
     * @throws IOException          if the files request fails or the project is unknown
     * @throws InterruptedException if the thread is interrupted
     */
    List<CurseForgeFile> files(String category, String projectSlug, String minecraftVersion)
            throws IOException, InterruptedException {
        requireCategory(category);
        Objects.requireNonNull(projectSlug, "projectSlug");
        Objects.requireNonNull(minecraftVersion, "minecraftVersion");
        ModJson mod = projectBySlug(category, projectSlug);
        List<FileJson> entries = filesAll(mod.id());
        var files = new ArrayList<CurseForgeFile>(entries.size());
        for (FileJson entry : entries) {
            if (entry == null || entry.fileName() == null) {
                throw new IOException("Invalid CurseForge file entry");
            }
            List<String> gameVersions = entry.gameVersions() == null ? List.of() : entry.gameVersions();
            if (!gameVersions.isEmpty() && !gameVersions.contains(minecraftVersion)) {
                continue;
            }
            if (!entry.isAvailable() || entry.isServerPack()) {
                continue;
            }
            String[] fileChecksums = checksums(entry.hashes());
            files.add(new CurseForgeFile(entry.id(), entry.modId(), entry.fileName(),
                    releaseType(entry.releaseType()), gameVersions, true, false,
                    entry.downloadUrl(), fileChecksums[0], fileChecksums[1], entry.fileLength()));
        }
        return List.copyOf(files);
    }

    /**
     * Resolves the download URL of a file: its direct URL when known,
     * otherwise the temporary download URL from the CurseForge API.
     *
     * @param file the file
     * @return the download URL
     * @throws IOException          if the download URL cannot be resolved
     * @throws InterruptedException if the thread is interrupted
     */
    String downloadUrl(CurseForgeFile file) throws IOException, InterruptedException {
        Objects.requireNonNull(file, "file");
        String url = file.downloadUrl();
        if (url != null) {
            return url;
        }
        URI endpoint = URI.create(apiEndpoint + "mods/" + file.modId() + "/files/" + file.id()
                + "/download-url");
        String json = store.readText(endpoint, headers());
        DownloadUrl response = Metadata.parse(json, DownloadUrl.class, endpoint.toString());
        return Metadata.required(response.data(), "download URL");
    }

    /**
     * Installs the release files of a CurseForge project for the given game
     * version into the game directory class folder ({@code mods}, {@code modpacks},
     * {@code resourcepacks}, {@code shaderpacks}, {@code worlds}, or
     * {@code datapacks}), verifying checksums and reporting progress.
     *
     * @param category      the class of the project
     * @param files         the release files to install
     * @param gameDirectory the game directory
     * @param listener      notified with progress for each installed file
     * @return the installed file paths
     * @throws IOException          if a download or verification fails
     * @throws InterruptedException if the thread is interrupted
     */
    List<Path> install(String category, List<CurseForgeFile> files, Path gameDirectory,
                       Consumer<InstallProgress> listener) throws IOException, InterruptedException {
        Objects.requireNonNull(listener, "listener");
        Path contentRoot = ArtifactStore.resolve(gameDirectory, contentDirectory(category));
        int total = files.size();
        var targets = new ArrayList<Path>(total);
        for (int i = 1; i <= total; i++) {
            CurseForgeFile file = files.get(i - 1);
            ArtifactStore.requirePath(file.fileName());
            Path target = ArtifactStore.resolve(contentRoot, file.fileName());
            String url = downloadUrl(file);
            ModrinthCatalog.requireDownloadHost(url, DOWNLOAD_HOSTS);
            ArtifactStore.Download download = download(target, url, file);
            boolean downloaded = store.ensure(download);
            targets.add(target);
            listener.accept(new InstallProgress(i, total, target, downloaded));
        }
        return List.copyOf(targets);
    }

    /**
     * Resolves a project slug to its ID through the search API, checking that
     * the found project really belongs to the requested class.
     *
     * @param category    the class of the project
     * @param projectSlug the project slug
     * @return the project metadata
     * @throws IOException          if the project cannot be found
     * @throws InterruptedException if the thread is interrupted
     */
    private ModJson projectBySlug(String category, String projectSlug)
            throws IOException, InterruptedException {
        List<ModJson> mods = searchAll(CLASS_IDS.get(category), projectSlug, null);
        if (mods.isEmpty()) {
            throw new IOException("No CurseForge " + category + " with slug: " + projectSlug);
        }
        ModJson mod = mods.get(0);
        if (mod.classId() != CLASS_IDS.get(category)) {
            throw new IOException("CurseForge slug " + projectSlug + " is not a " + category);
        }
        return mod;
    }

    /**
     * Fetches every page of the projects search.
     *
     * @param classId     the CurseForge class ID
     * @param slug        the optional project slug filter
     * @param searchFilter the optional search query filter
     * @return all matching projects
     * @throws IOException          if a page cannot be read
     * @throws InterruptedException if the thread is interrupted
     */
    private List<ModJson> searchAll(int classId, String slug, String searchFilter)
            throws IOException, InterruptedException {
        var all = new ArrayList<ModJson>();
        int index = 1;
        while (true) {
            String url = apiEndpoint + "mods/search?gameId=" + GAME_ID + "&classId=" + classId
                    + (slug == null ? "" : "&slug=" + URLEncoder.encode(slug, StandardCharsets.UTF_8))
                    + (searchFilter == null || searchFilter.isBlank() ? "" : "&searchFilter="
                        + URLEncoder.encode(searchFilter, StandardCharsets.UTF_8))
                    + "&index=" + index + "&pageSize=" + PAGE_SIZE;
            SearchJson response = Metadata.parse(store.readText(URI.create(url), headers()), SearchJson.class, url);
            if (response.data() == null || response.data().isEmpty()) {
                break;
            }
            all.addAll(response.data());
            Pagination pagination = response.pagination();
            if (pagination == null || pagination.index() * pagination.pageSize() >= pagination.totalCount()) {
                break;
            }
            index++;
        }
        return all;
    }

    /**
     * Fetches every page of a project's files.
     *
     * @param projectId the project ID
     * @return all files of the project
     * @throws IOException          if a page cannot be read
     * @throws InterruptedException if the thread is interrupted
     */
    private List<FileJson> filesAll(long projectId)
            throws IOException, InterruptedException {
        var all = new ArrayList<FileJson>();
        int index = 1;
        while (true) {
            String url = apiEndpoint + "mods/" + projectId + "/files?index=" + index
                    + "&pageSize=" + PAGE_SIZE;
            FilesJson response = Metadata.parse(store.readText(URI.create(url), headers()), FilesJson.class, url);
            if (response.data() == null || response.data().isEmpty()) {
                break;
            }
            all.addAll(response.data());
            Pagination pagination = response.pagination();
            if (pagination == null || pagination.index() * pagination.pageSize() >= pagination.totalCount()) {
                break;
            }
            index++;
        }
        return all;
    }

    /**
     * Builds the request headers, including the API key when set.
     */
    private Map<String, String> headers() {
        if (apiKey == null) {
            return Map.of();
        }
        return Map.of("x-api-key", apiKey);
    }

    /**
     * A CurseForge search response.
     *
     * @param data       the found projects
     * @param pagination the response pagination
     */
    private record SearchJson(List<ModJson> data, Pagination pagination) {
    }

    /**
     * A CurseForge project from the search response.
     *
     * @param id      the project ID
     * @param name    the project name
     * @param slug    the project slug
     * @param gameId  the game ID
     * @param classId the class ID
     */
    private record ModJson(long id, String name, String slug, long gameId, int classId) {
    }

    /**
     * A CurseForge file list response.
     *
     * @param data       the files
     * @param pagination the response pagination
     */
    private record FilesJson(List<FileJson> data, Pagination pagination) {
    }

    /**
     * A CurseForge file from the file list response.
     *
     * @param id           the file ID
     * @param modId        the ID of the project the file belongs to
     * @param fileName     the file name
     * @param releaseType  the release type ({@code 1}, {@code 2}, or {@code 3})
     * @param gameVersions the game versions
     * @param isAvailable  whether the file is available
     * @param isServerPack whether the file is a server pack
     * @param hashes       the file hashes
     * @param fileLength   the file size in bytes
     * @param downloadUrl  the direct download URL, or null
     */
    private record FileJson(long id, long modId, String fileName, Integer releaseType,
                            List<String> gameVersions, boolean isAvailable, boolean isServerPack,
                            List<HashJson> hashes, Long fileLength, String downloadUrl) {
    }

    /**
     * A hash of a CurseForge file.
     *
     * @param algo  the hash algorithm ({@code 1} SHA-1, {@code 2} MD5)
     * @param value the hash value
     */
    private record HashJson(int algo, String value) {
    }

    /**
     * A download URL response.
     *
     * @param data the download URL
     */
    private record DownloadUrl(String data) {
    }

    /**
     * Pagination info returned by paginated CurseForge endpoints.
     *
     * @param index      the 1-based page index
     * @param pageSize   the page size
     * @param totalCount the total number of results
     */
    private record Pagination(int index, int pageSize, int totalCount) {
    }
}
