package io.github.kotykua.litemc;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Accesses Modrinth: listing projects, listing versions, and downloading
 * version files into a game directory.
 */
final class ModrinthCatalog {
    /** The Modrinth API endpoint. */
    static final URI API = URI.create("https://api.modrinth.com/v2/");
    /** Supported Modrinth content categories. */
    static final Set<String> CATEGORIES = Set.of("mod", "resourcepack", "datapack", "shader", "modpack");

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
