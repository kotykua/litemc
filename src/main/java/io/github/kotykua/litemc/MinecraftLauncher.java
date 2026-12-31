package io.github.kotykua.litemc;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Entry point of the LiteMC library: provides Minecraft version catalogs,
 * version info, installation of versions, loaders, OptiFine, Modrinth and
 * CurseForge content, JDKs, and Microsoft account login.
 */
public final class MinecraftLauncher {
    /**
     * The Mojang version manifest URL.
     */
    private static final URI MANIFEST = URI.create("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json");
    /**
     * The Mojang version content base URL.
     */
    private static final URI OBJECTS = URI.create("https://resources.download.minecraft.net/");

    /**
     * the cache directory holding downloaded files.
     */
    private final Path cacheDirectory;
    /**
     * the Minecraft version manifest URI.
     */
    private final URI manifestUri;
    /**
     * the artifact store used for downloads.
     */
    private final ArtifactStore store;
    /**
     * the client installer.
     */
    private final Installer installer;
    /**
     * the platform used when filtering libraries.
     */
    private final Platform platform;
    /**
     * the loader catalogs.
     */
    private final LoaderCatalog loaders;
    /**
     * the OptiFine catalog.
     */
    private final OptiFineCatalog optiFine;
    /**
     * the Modrinth catalog.
     */
    private final ModrinthCatalog modrinth;
    /**
     * the CurseForge catalog.
     */
    private final CurseForgeCatalog curseForge;
    /**
     * the third-party installer (Forge/OptiFine/LiteLoader).
     */
    private final ThirdPartyInstaller thirdParty;
    /**
     * the JDK catalog.
     */
    private final JdkCatalog jdkCatalog;
    /**
     * the JDK installer.
     */
    private final JdkInstaller jdkInstaller;
    /**
     * the Microsoft login function, replaceable for tests.
     */
    volatile MicrosoftLogin microsoftLogin = MicrosoftAccount::login;
    /**
     * the cached version catalog snapshot.
     */
    private volatile CatalogSnapshot snapshot;

    /**
     * Creates a launcher that uses the public Mojang manifest and asset
     * base URL, the current platform, and the default loader endpoints.
     *
     * @param cacheDirectory the cache directory
     */
    public MinecraftLauncher(Path cacheDirectory) {
        this(cacheDirectory, MANIFEST, OBJECTS, Platform.current(),
                LoaderCatalog.defaultEndpoints(), OptiFineCatalog.BMCLAPI,
                URI.create(JdkCatalog.ADOPTIUM_LATEST), ModrinthCatalog.API,
                CurseForgeCatalog.API, null);
    }

    /**
     * Creates a launcher that uses the public endpoints and the given
     * CurseForge API key, issued from the CurseForge developer console.
     *
     * @param cacheDirectory   the cache directory
     * @param curseforgeApiKey the CurseForge API key
     */
    public MinecraftLauncher(Path cacheDirectory, String curseforgeApiKey) {
        this(cacheDirectory, MANIFEST, OBJECTS, Platform.current(),
                LoaderCatalog.defaultEndpoints(), OptiFineCatalog.BMCLAPI,
                URI.create(JdkCatalog.ADOPTIUM_LATEST), ModrinthCatalog.API,
                CurseForgeCatalog.API, curseforgeApiKey);
    }

    /**
     * Creates a launcher with explicit endpoints and component endpoints.
     *
     * @param cacheDirectory   the cache directory
     * @param manifestUri      the version manifest URL
     * @param assetsUri        the version content base URL
     * @param platform         the target platform
     * @param loaderEndpoints  the loader endpoints
     * @param optiFineApi      the OptiFine API endpoint
     * @param adoptiumApi      the Adoptium API endpoint
     * @param modrinthApi      the Modrinth API endpoint
     * @param curseforgeApi    the CurseForge API endpoint
     * @param curseforgeApiKey the CurseForge API key
     */
    MinecraftLauncher(Path cacheDirectory, URI manifestUri, URI assetsUri, Platform platform,
                      Map<Loader, URI> loaderEndpoints, URI optiFineApi, URI adoptiumApi, URI modrinthApi,
                      URI curseforgeApi, String curseforgeApiKey) {
        this.cacheDirectory = Objects.requireNonNull(cacheDirectory, "cacheDirectory").toAbsolutePath().normalize();
        this.manifestUri = manifestUri;
        this.store = new ArtifactStore(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build());
        this.installer = new Installer(this.cacheDirectory, store, assetsUri, platform);
        this.platform = platform;
        this.loaders = new LoaderCatalog(this.cacheDirectory, store, loaderEndpoints);
        this.optiFine = new OptiFineCatalog(this.cacheDirectory, store, optiFineApi);
        this.modrinth = new ModrinthCatalog(store, modrinthApi);
        this.thirdParty = new ThirdPartyInstaller(store, installer);
        this.jdkCatalog = new JdkCatalog(store, adoptiumApi);
        this.jdkInstaller = new JdkInstaller(this.cacheDirectory, store);
        this.curseForge = new CurseForgeCatalog(store,
                Objects.requireNonNull(curseforgeApi, "curseforgeApi"), curseforgeApiKey);
    }

    /**
     * Creates a launcher with the public manifest and default component endpoints.
     *
     * @param cacheDirectory the cache directory
     * @param manifestUri    the version manifest URL
     * @param assetsUri      the version content base URL
     * @param platform       the target platform
     */
    MinecraftLauncher(Path cacheDirectory, URI manifestUri, URI assetsUri, Platform platform) {
        this(cacheDirectory, manifestUri, assetsUri, platform, LoaderCatalog.defaultEndpoints(),
                OptiFineCatalog.BMCLAPI, URI.create(JdkCatalog.ADOPTIUM_LATEST), ModrinthCatalog.API,
                CurseForgeCatalog.API, null);
    }

    /**
     * Creates a launcher with explicit loader and OptiFine endpoints.
     *
     * @param cacheDirectory  the cache directory
     * @param manifestUri     the version manifest URL
     * @param assetsUri       the version content base URL
     * @param platform        the target platform
     * @param loaderEndpoints the loader endpoints
     * @param optiFineApi     the OptiFine API endpoint
     */
    MinecraftLauncher(Path cacheDirectory, URI manifestUri, URI assetsUri, Platform platform,
                      Map<Loader, URI> loaderEndpoints, URI optiFineApi) {
        this(cacheDirectory, manifestUri, assetsUri, platform, loaderEndpoints, optiFineApi,
                URI.create(JdkCatalog.ADOPTIUM_LATEST), ModrinthCatalog.API,
                CurseForgeCatalog.API, null);
    }

    /**
     * Normalizes a directory path.
     *
     * @param directory the directory
     * @return the normalized absolute path
     * @throws NullPointerException if the directory is null
     */
    private static Path gamePath(Path directory) {
        return Objects.requireNonNull(directory, "gameDirectory").toAbsolutePath().normalize();
    }

    /**
     * Checks whether a Modrinth file is a .mrpack archive.
     *
     * @param file the file to check
     * @return whether the file name ends with .mrpack
     */
    private static boolean isMrpack(ModrinthFile file) {
        return file.filename().toLowerCase(Locale.ROOT).endsWith(".mrpack");
    }

    /**
     * Parses the version manifest JSON into a catalog snapshot.
     *
     * @param json the manifest JSON
     * @return the catalog snapshot
     * @throws IOException if the manifest is invalid
     */
    private static CatalogSnapshot parseCatalog(String json) throws IOException {
        Metadata.Manifest manifest = Metadata.parse(json, Metadata.Manifest.class, "version catalog");
        Metadata.Latest latest = Metadata.required(manifest.latest(), "latest versions");
        Map<String, Metadata.Entry> entries = new LinkedHashMap<>();
        for (Metadata.Entry entry : Metadata.required(manifest.versions(), "versions")) {
            String id = Metadata.required(entry.id(), "version ID");
            Metadata.required(entry.type(), "version type");
            Metadata.required(entry.url(), "version URL");
            Metadata.required(entry.sha1(), "version checksum");
            if (entries.putIfAbsent(id, entry) != null) {
                throw new IOException("Duplicate version ID: " + id);
            }
        }
        if (latest.release() == null || latest.snapshot() == null
                || !entries.containsKey(latest.release()) || !entries.containsKey(latest.snapshot())) {
            throw new IOException("Latest versions are missing from the catalog");
        }
        var catalog = new VersionCatalog(latest.release(), latest.snapshot(), entries.values().stream()
                .map(entry -> new VersionCatalog.Version(entry.id(), entry.type()))
                .toList());
        return new CatalogSnapshot(catalog, Map.copyOf(entries));
    }

    /**
     * Maps a modpack dependency ID to its loader.
     *
     * @param dependency the modpack dependency ID
     * @return the loader
     */
    private static Loader loader(String dependency) {
        return switch (dependency) {
            case "forge" -> Loader.FORGE;
            case "neoforge" -> Loader.NEOFORGE;
            case "fabric-loader" -> Loader.FABRIC;
            case "quilt-loader" -> Loader.QUILT;
            default -> throw new IllegalArgumentException("Unknown loader dependency: " + dependency);
        };
    }

    /**
     * Returns the version of the project to install a modpack from. Release
     * versions win; otherwise the first version with a .mrpack file is used.
     *
     * @param versions the versions of the project
     * @return the version with a .mrpack file, or null if there is none
     */
    private static ModrinthVersion mrpackVersion(List<ModrinthVersion> versions) {
        ModrinthVersion fallback = null;
        for (ModrinthVersion version : versions) {
            if (version.files().stream().anyMatch(MinecraftLauncher::isMrpack)) {
                if ("release".equals(version.versionType())) {
                    return version;
                }
                if (fallback == null) {
                    fallback = version;
                }
            }
        }
        return fallback;
    }

    /**
     * Returns the version catalog (latest release and snapshot, all versions).
     * The catalog is refreshed from the manifest if no cached snapshot exists.
     *
     * @return the version catalog
     * @throws IOException          if the manifest cannot be read or parsed
     * @throws InterruptedException if the thread is interrupted
     */
    public VersionCatalog versions() throws IOException, InterruptedException {
        return refreshCatalog().catalog();
    }

    /**
     * Loads the metadata of a single Minecraft version by its ID.
     *
     * @param versionId the version ID
     * @return the version info
     * @throws IOException          if the version metadata cannot be read or parsed
     * @throws InterruptedException if the thread is interrupted
     */
    public VersionInfo versionInfo(String versionId) throws IOException, InterruptedException {
        return installer.info(loadVersion(versionId));
    }

    /**
     * Installs the latest Temurin JDK for Java 17 (the default for current
     * versions).
     *
     * @return the JDK home directory
     * @throws IOException          if no matching JDK is found
     * @throws InterruptedException if the thread is interrupted
     */
    public Path installJdk() throws IOException, InterruptedException {
        return installJdk(17);
    }

    /**
     * Installs the latest Temurin JDK for the given Java major version.
     *
     * @param majorVersion the Java major version (e.g. 17)
     * @return the JDK home directory
     * @throws IOException          if no matching JDK is found
     * @throws InterruptedException if the thread is interrupted
     */
    public Path installJdk(int majorVersion) throws IOException, InterruptedException {
        JdkCatalog.JdkAsset asset = jdkCatalog.latest(majorVersion, platform);
        return jdkInstaller.install(asset);
    }

    /**
     * Installs the latest Temurin JDK required by the given version.
     *
     * @param versionId the version ID
     * @return the JDK home directory
     * @throws IOException          if the version or the matching JDK cannot be resolved
     * @throws InterruptedException if the thread is interrupted
     */
    public Path installJdkFor(String versionId) throws IOException, InterruptedException {
        Objects.requireNonNull(versionId, "versionId");
        return installJdk(versionInfo(versionId).javaMajorVersion());
    }

    /**
     * Installs a vanilla version into the given game directory.
     *
     * @param versionId     the version ID
     * @param gameDirectory the game directory to install into
     * @return the resulting installation
     * @throws IOException          if an installation step fails
     * @throws InterruptedException if the thread is interrupted
     */
    public Installation install(String versionId, Path gameDirectory) throws IOException, InterruptedException {
        return install(versionId, gameDirectory, progress -> {
        });
    }

    /**
     * Installs a vanilla version into the given game directory, reporting
     * progress through the listener.
     *
     * @param versionId     the version ID
     * @param gameDirectory the game directory to install into
     * @param listener      receives progress for each processed file
     * @return the resulting installation
     * @throws IOException          if an installation step fails
     * @throws InterruptedException if the thread is interrupted
     */
    public Installation install(String versionId, Path gameDirectory, Consumer<InstallProgress> listener)
            throws IOException, InterruptedException {
        return installer.install(loadVersion(versionId), gamePath(gameDirectory), Objects.requireNonNull(listener, "listener"));
    }

    /**
     * Lists known loader versions for a Minecraft version.
     *
     * @param loader           the loader
     * @param minecraftVersion the Minecraft version
     * @return the loader versions
     * @throws IOException          if the loader versions cannot be fetched
     * @throws InterruptedException if the thread is interrupted
     */
    public List<String> loaderVersions(Loader loader, String minecraftVersion) throws IOException, InterruptedException {
        return loaders.versions(Objects.requireNonNull(loader, "loader"), minecraftVersion);
    }

    /**
     * Installs a loader version (Forge, NeoForge, Fabric, Quilt, or LiteLoader)
     * into the given game directory. Forge and NeoForge are run in their own
     * directories under {@code loaders/}; other loaders install a profile that
     * inherits from the vanilla version.
     *
     * @param loader           the loader
     * @param minecraftVersion the Minecraft version
     * @param loaderVersion    the loader version
     * @param gameDirectory    the game directory to install into
     * @return the resulting installation
     * @throws IOException          if an installation step fails
     * @throws InterruptedException if the thread is interrupted
     */
    public Installation install(Loader loader, String minecraftVersion, String loaderVersion, Path gameDirectory)
            throws IOException, InterruptedException {
        return install(loader, minecraftVersion, loaderVersion, gameDirectory, progress -> {
        });
    }

    /**
     * Installs a loader version into the given game directory, reporting
     * progress through the listener.
     *
     * @param loader           the loader
     * @param minecraftVersion the Minecraft version
     * @param loaderVersion    the loader version
     * @param gameDirectory    the game directory to install into
     * @param listener         receives progress for each processed file
     * @return the resulting installation
     * @throws IOException          if an installation step fails
     * @throws InterruptedException if the thread is interrupted
     */
    public Installation install(Loader loader, String minecraftVersion, String loaderVersion, Path gameDirectory,
                                Consumer<InstallProgress> listener) throws IOException, InterruptedException {
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(listener, "listener");
        Path directory = gamePath(gameDirectory);
        String minecraft = LoaderCatalog.segment(minecraftVersion);
        String version = LoaderCatalog.segment(loaderVersion);
        Metadata.Client vanilla = loadVersion(minecraft);
        if (loader == Loader.FORGE || loader == Loader.NEOFORGE) {
            Path root = cacheDirectory.resolve("loaders").resolve(LoaderCatalog.directoryName(loader))
                    .resolve(minecraft).resolve(version);
            Path jar = loaders.installer(loader, minecraft, version);
            return installGenerated(vanilla, root, directory, listener,
                    repair -> thirdParty.forge(root, jar, vanilla, repair));
        }
        Path libraries = cacheDirectory.resolve("libraries");
        Metadata.Client profile = loaders.profile(loader, minecraft, version, libraries);
        return installer.install(LoaderProfiles.merge(vanilla, profile, platform), vanilla, libraries, directory, listener);
    }

    /**
     * Lists OptiFine builds.
     *
     * @return all versions
     * @throws IOException          if the OptiFine catalog cannot be fetched
     * @throws InterruptedException if the thread is interrupted
     */
    public List<OptiFineVersion> optiFineVersions() throws IOException, InterruptedException {
        return optiFine.versions();
    }

    /**
     * Lists OptiFine builds for a Minecraft version.
     *
     * @param minecraftVersion the Minecraft version
     * @return the builds for the version
     * @throws IOException          if the OptiFine catalog cannot be fetched
     * @throws InterruptedException if the thread is interrupted
     */
    public List<OptiFineVersion> optiFineVersions(String minecraftVersion) throws IOException, InterruptedException {
        return optiFine.versions(minecraftVersion);
    }

    /**
     * Installs an OptiFine version into the given game directory.
     *
     * @param version       the OptiFine version
     * @param gameDirectory the game directory to install into
     * @return the resulting installation
     * @throws IOException          if an installation step fails
     * @throws InterruptedException if the thread is interrupted
     */
    public Installation installOptiFine(OptiFineVersion version, Path gameDirectory)
            throws IOException, InterruptedException {
        return installOptiFine(version, gameDirectory, progress -> {
        });
    }

    /**
     * Installs an OptiFine version into the given game directory,
     * reporting progress through the listener.
     *
     * @param version       the OptiFine version
     * @param gameDirectory the game directory to install into
     * @param listener      receives progress for each processed file
     * @return the resulting installation
     * @throws IOException          if an installation step fails
     * @throws InterruptedException if the thread is interrupted
     */
    public Installation installOptiFine(OptiFineVersion version, Path gameDirectory, Consumer<InstallProgress> listener)
            throws IOException, InterruptedException {
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(listener, "listener");
        Path directory = gamePath(gameDirectory);
        Metadata.Client vanilla = loadVersion(LoaderCatalog.segment(version.minecraftVersion()));
        Path jar = optiFine.installer(version);
        return installOptiFine(vanilla, jar, directory, listener);
    }

    /**
     * Lists Modrinth projects of the given category.
     *
     * @param category the category
     * @return the projects
     * @throws IOException          if the Modrinth search fails
     * @throws InterruptedException if the thread is interrupted
     */
    public List<ModrinthProject> modrinthProjects(String category) throws IOException, InterruptedException {
        return modrinthProjects(category, null);
    }

    /**
     * Lists Modrinth projects of the given category, optionally filtering
     * by a search query matched against project titles and slugs.
     *
     * @param category the category
     * @param query    the optional search query, or null to list all projects
     * @return the projects
     * @throws IOException          if the Modrinth search fails
     * @throws InterruptedException if the thread is interrupted
     */
    public List<ModrinthProject> modrinthProjects(String category, String query)
            throws IOException, InterruptedException {
        return modrinth.projects(ModrinthCatalog.requireCategory(category), query);
    }

    /**
     * Lists versions of a Modrinth project that support a Minecraft version.
     *
     * @param projectSlug      the project slug
     * @param minecraftVersion the Minecraft version
     * @return the matching versions
     * @throws IOException          if the Modrinth versions request fails
     * @throws InterruptedException if the thread is interrupted
     */
    public List<ModrinthVersion> modrinthVersions(String projectSlug, String minecraftVersion)
            throws IOException, InterruptedException {
        Objects.requireNonNull(projectSlug, "projectSlug");
        Objects.requireNonNull(minecraftVersion, "minecraftVersion");
        return modrinth.versions(projectSlug, minecraftVersion);
    }

    /**
     * Installs the release version of a Modrinth project for a Minecraft
     * version into the game directory.
     *
     * @param category         the Modrinth category
     * @param projectSlug      the project slug
     * @param minecraftVersion the Minecraft version
     * @param gameDirectory    the game directory to install into
     * @return the installed file paths
     * @throws IOException          if the project has no version for the game version
     * @throws InterruptedException if the thread is interrupted
     */
    public List<Path> installModrinth(String category, String projectSlug, String minecraftVersion,
                                      Path gameDirectory)
            throws IOException, InterruptedException {
        return installModrinth(category, projectSlug, minecraftVersion, gameDirectory, progress -> {
        });
    }

    /**
     * Installs the release version of a Modrinth project into the game
     * directory, reporting progress through the listener.
     *
     * @param category         the Modrinth category
     * @param projectSlug      the project slug
     * @param minecraftVersion the Minecraft version
     * @param gameDirectory    the game directory to install into
     * @param listener         receives progress for each downloaded file
     * @return the installed file paths
     * @throws IOException          if the project has no version for the game version
     * @throws InterruptedException if the thread is interrupted
     */
    public List<Path> installModrinth(String category, String projectSlug, String minecraftVersion,
                                      Path gameDirectory, Consumer<InstallProgress> listener)
            throws IOException, InterruptedException {
        Objects.requireNonNull(listener, "listener");
        Path directory = gamePath(gameDirectory);
        String validCategory = ModrinthCatalog.requireCategory(category);
        List<ModrinthVersion> versions = modrinthVersions(projectSlug, minecraftVersion);
        if ("modpack".equals(validCategory)) {
            ModrinthVersion packVersion = mrpackVersion(versions);
            if (packVersion != null) {
                return installPack(packVersion, minecraftVersion, directory, listener).files();
            }
        }
        if (versions.isEmpty()) {
            throw new IOException("No Modrinth version of " + projectSlug
                    + " supports Minecraft " + minecraftVersion);
        }
        ModrinthVersion version = versions.stream()
                .filter(candidate -> "release".equals(candidate.versionType()))
                .findFirst()
                .orElse(versions.get(0));
        if (version.files().isEmpty()) {
            throw new IOException("Modrinth version " + version.id() + " of " + projectSlug + " has no files");
        }
        return modrinth.install(validCategory, version, directory, listener);
    }

    /**
     * Lists CurseForge projects of the given class.
     *
     * @param category the class ({@code mod}, {@code modpack}, {@code resourcepack},
     *                 {@code shader}, {@code world}, or {@code datapack})
     * @return the projects
     * @throws IOException          if the search request fails
     * @throws InterruptedException if the thread is interrupted
     */
    public List<CurseForgeProject> curseForgeProjects(String category) throws IOException, InterruptedException {
        return curseForgeProjects(category, null);
    }

    /**
     * Lists CurseForge projects of the given class, optionally filtering by
     * a search query matched against project names and slugs.
     *
     * @param category the class ({@code mod}, {@code modpack}, {@code resourcepack},
     *                 {@code shader}, {@code world}, or {@code datapack})
     * @param query    the optional search query, or null to list all projects
     * @return the projects
     * @throws IOException          if the search request fails
     * @throws InterruptedException if the thread is interrupted
     */
    public List<CurseForgeProject> curseForgeProjects(String category, String query)
            throws IOException, InterruptedException {
        Objects.requireNonNull(category, "category");
        return curseForge.projects(CurseForgeCatalog.requireCategory(category), query);
    }

    /**
     * Lists files of a CurseForge project that support the given game version.
     * Files with no declared game versions (e.g. modpack contents) are kept.
     *
     * @param category         the class of the project
     * @param projectSlug      the project slug
     * @param minecraftVersion the Minecraft version
     * @return the matching files
     * @throws IOException          if the project or its files cannot be found
     * @throws InterruptedException if the thread is interrupted
     */
    public List<CurseForgeFile> curseForgeFiles(String category, String projectSlug, String minecraftVersion)
            throws IOException, InterruptedException {
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(projectSlug, "projectSlug");
        Objects.requireNonNull(minecraftVersion, "minecraftVersion");
        return curseForge.files(CurseForgeCatalog.requireCategory(category), projectSlug, minecraftVersion);
    }

    /**
     * Installs the files of a CurseForge project for the given game version
     * into the game directory class folder ({@code mods}, {@code modpacks},
     * {@code resourcepacks}, {@code shaderpacks}, {@code worlds}, or
     * {@code datapacks}).
     *
     * @param category         the class of the project
     * @param projectSlug      the project slug
     * @param minecraftVersion the Minecraft version
     * @param gameDirectory    the game directory to install into
     * @return the installed file paths
     * @throws IOException          if no matching files exist or installation fails
     * @throws InterruptedException if the thread is interrupted
     */
    public List<Path> installCurseForge(String category, String projectSlug, String minecraftVersion,
                                        Path gameDirectory)
            throws IOException, InterruptedException {
        return installCurseForge(category, projectSlug, minecraftVersion, gameDirectory, progress -> {
        });
    }

    /**
     * Installs the files of a CurseForge project into the game directory,
     * reporting progress through the listener.
     *
     * @param category         the class of the project
     * @param projectSlug      the project slug
     * @param minecraftVersion the Minecraft version
     * @param gameDirectory    the game directory to install into
     * @param listener         receives progress for each downloaded file
     * @return the installed file paths
     * @throws IOException          if no matching files exist or installation fails
     * @throws InterruptedException if the thread is interrupted
     */
    public List<Path> installCurseForge(String category, String projectSlug, String minecraftVersion,
                                        Path gameDirectory, Consumer<InstallProgress> listener)
            throws IOException, InterruptedException {
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(projectSlug, "projectSlug");
        Objects.requireNonNull(minecraftVersion, "minecraftVersion");
        Objects.requireNonNull(listener, "listener");
        Path directory = gamePath(gameDirectory);
        List<CurseForgeFile> files = curseForge.files(CurseForgeCatalog.requireCategory(category), projectSlug,
                minecraftVersion);
        List<CurseForgeFile> releases = files.stream()
                .filter(candidate -> "release".equals(candidate.releaseType()))
                .toList();
        if (releases.isEmpty()) {
            throw new IOException("No CurseForge release files of " + projectSlug
                    + " support Minecraft " + minecraftVersion);
        }
        return curseForge.install(CurseForgeCatalog.requireCategory(category), List.of(releases.get(0)),
                directory, listener);
    }

    /**
     * Installs a Modrinth modpack (.mrpack) of the given project for the
     * given Minecraft version into the game directory: the client and loaders
     * the pack depends on are installed from the pack index, then the pack
     * files and overrides are deployed into the same directory. The pack
     * archive is downloaded to the cache and reused when it already matches.
     *
     * @param projectSlug      the modpack project slug
     * @param minecraftVersion the Minecraft version
     * @param gameDirectory    the game directory to install into
     * @return the modpack installation
     * @throws IOException          if no .mrpack file is found or installation fails
     * @throws InterruptedException if the thread is interrupted
     */
    public ModpackInstallation installModpack(String projectSlug, String minecraftVersion, Path gameDirectory)
            throws IOException, InterruptedException {
        return installModpack(projectSlug, minecraftVersion, gameDirectory, progress -> {
        });
    }

    /**
     * Installs a Modrinth modpack (.mrpack) into the game directory,
     * reporting progress through the listener. Optional pack files are
     * installed; use {@link #installModpack(String, String, Path, Consumer, boolean)}
     * to skip them.
     *
     * @param projectSlug      the modpack project slug
     * @param minecraftVersion the Minecraft version
     * @param gameDirectory    the game directory to install into
     * @param listener         receives progress updates during installation
     * @return the modpack installation
     * @throws IOException          if no .mrpack file is found or installation fails
     * @throws InterruptedException if the thread is interrupted
     */
    public ModpackInstallation installModpack(String projectSlug, String minecraftVersion, Path gameDirectory,
                                              Consumer<InstallProgress> listener)
            throws IOException, InterruptedException {
        return installModpack(projectSlug, minecraftVersion, gameDirectory, listener, true);
    }

    /**
     * Installs a Modrinth modpack (.mrpack) into the game directory,
     * reporting progress through the listener and choosing whether optional
     * files are installed.
     *
     * @param projectSlug          the modpack project slug
     * @param minecraftVersion     the Minecraft version
     * @param gameDirectory        the game directory to install into
     * @param listener             receives progress updates during installation
     * @param includeOptionalFiles whether files marked optional are installed
     * @return the modpack installation
     * @throws IOException          if no .mrpack file is found or installation fails
     * @throws InterruptedException if the thread is interrupted
     */
    public ModpackInstallation installModpack(String projectSlug, String minecraftVersion, Path gameDirectory,
                                              Consumer<InstallProgress> listener, boolean includeOptionalFiles)
            throws IOException, InterruptedException {
        Objects.requireNonNull(projectSlug, "projectSlug");
        Objects.requireNonNull(minecraftVersion, "minecraftVersion");
        Objects.requireNonNull(listener, "listener");
        Path directory = gamePath(gameDirectory);
        List<ModrinthVersion> versions = modrinthVersions(projectSlug, minecraftVersion);
        ModrinthVersion packVersion = mrpackVersion(versions);
        if (packVersion == null) {
            throw new IOException("No .mrpack file of " + projectSlug
                    + " supports Minecraft " + minecraftVersion);
        }
        return installPack(packVersion, minecraftVersion, directory, listener, includeOptionalFiles);
    }

    /**
     * Installs a modpack (.mrpack) from a local file path into the game
     * directory: the client and loaders the pack depends on are installed
     * from the pack index, then the pack files and overrides are deployed
     * into the same directory.
     *
     * @param pack          the .mrpack file path
     * @param gameDirectory the game directory to install into
     * @return the modpack installation
     * @throws IOException if the file is not a .mrpack archive or installation fails
     * @throws InterruptedException if the thread is interrupted
     */
    public ModpackInstallation installModpack(Path pack, Path gameDirectory)
            throws IOException, InterruptedException {
        return installModpack(pack, gameDirectory, progress -> {
        });
    }

    /**
     * Installs a modpack (.mrpack) from a local file path into the game
     * directory, reporting progress through the listener.
     *
     * @param pack          the .mrpack file path
     * @param gameDirectory the game directory to install into
     * @param listener     receives progress updates during installation
     * @return the modpack installation
     * @throws IOException if the file is not a .mrpack archive or installation fails
     * @throws InterruptedException if the thread is interrupted
     */
    public ModpackInstallation installModpack(Path pack, Path gameDirectory,
                                              Consumer<InstallProgress> listener)
            throws IOException, InterruptedException {
        return installModpack(pack, gameDirectory, listener, true);
    }

    /**
     * Installs a modpack (.mrpack) from a local file path into the game
     * directory, reporting progress through the listener and choosing
     * whether optional files are installed.
     *
     * @param pack                the .mrpack file path
     * @param gameDirectory        the game directory to install into
     * @param listener             receives progress updates during installation
     * @param includeOptionalFiles whether files marked optional are installed
     * @return the modpack installation
     * @throws IOException if the file is not a .mrpack archive or installation fails
     * @throws InterruptedException if the thread is interrupted
     */
    public ModpackInstallation installModpack(Path pack, Path gameDirectory,
                                              Consumer<InstallProgress> listener, boolean includeOptionalFiles)
            throws IOException, InterruptedException {
        Objects.requireNonNull(pack, "pack");
        Objects.requireNonNull(listener, "listener");
        Path file = localMrpack(pack);
        MrpackIndex index = ModrinthCatalog.indexOf(file);
        Path directory = gamePath(gameDirectory);
        return deployPack(file, index, null, directory, listener, includeOptionalFiles);
    }

    /**
     * Installs a released modpack version into the game directory.
     *
     * @param packVersion      the version holding the .mrpack file
     * @param minecraftVersion the requested Minecraft version
     * @param directory        the normalized game directory
     * @param listener         receives progress updates during installation
     * @return the modpack installation
     * @throws IOException          if pack download, validation, or installation fails
     * @throws InterruptedException if the thread is interrupted
     */
    private ModpackInstallation installPack(ModrinthVersion packVersion,
                                            String minecraftVersion, Path directory,
                                            Consumer<InstallProgress> listener)
            throws IOException, InterruptedException {
        return installPack(packVersion, minecraftVersion, directory, listener, true);
    }

    /**
     * Installs a released modpack version into the game directory.
     *
     * @param packVersion          the version holding the .mrpack file
     * @param minecraftVersion     the requested Minecraft version
     * @param directory            the normalized game directory
     * @param listener             receives progress updates during installation
     * @param includeOptionalFiles whether files marked optional are installed
     * @return the modpack installation
     * @throws IOException          if pack download, validation, or installation fails
     * @throws InterruptedException if the thread is interrupted
     */
    private ModpackInstallation installPack(ModrinthVersion packVersion,
                                            String minecraftVersion, Path directory,
                                            Consumer<InstallProgress> listener, boolean includeOptionalFiles)
            throws IOException, InterruptedException {
        ModrinthFile pack = packVersion.files().stream().filter(MinecraftLauncher::isMrpack)
                .reduce((first, second) -> second.primary() ? second : first).orElseThrow();
        ModrinthCatalog.requireDownloadHost(pack.url());
        Path target = ArtifactStore.resolve(
                ArtifactStore.resolve(cacheDirectory.resolve("modpacks"), packVersion.id()), pack.filename());
        Files.createDirectories(target.getParent());
        store.ensure(ArtifactStore.download(target, pack.url(),
                pack.sha1() != null ? pack.sha1() : pack.sha512(),
                pack.size()));
        MrpackIndex index = ModrinthCatalog.indexOf(target);
        return deployPack(target, index, minecraftVersion, directory, listener, includeOptionalFiles);
    }

    /**
     * Runs the modpack installation cycle from a pack archive and its index:
     * the client and loaders the pack depends on are installed first, then the
     * pack files and overrides are deployed into the same directory.
     *
     * @param pack                  the .mrpack archive
     * @param index                 the validated pack index
     * @param requestedMinecraft    the Minecraft version the caller asked for,
     *                              or null to take the pack's own dependency
     * @param directory             the normalized game directory
     * @param listener              receives progress updates during installation
     * @param includeOptionalFiles  whether files marked optional are installed
     * @return the modpack installation
     * @throws IOException          if validation or installation fails
     * @throws InterruptedException if the thread is interrupted
     */
    private ModpackInstallation deployPack(Path pack, MrpackIndex index, String requestedMinecraft,
                                           Path directory, Consumer<InstallProgress> listener,
                                           boolean includeOptionalFiles)
            throws IOException, InterruptedException {
        String minecraft = index.dependencies().get("minecraft");
        if (requestedMinecraft != null && !requestedMinecraft.equals(minecraft)) {
            throw new IOException("Modpack " + index.name() + " requires Minecraft " + minecraft
                    + ", requested " + requestedMinecraft);
        }
        Installation installation = install(minecraft, directory, listener);
        var loaderDependencies = Stream.of("forge", "neoforge", "fabric-loader", "quilt-loader")
                .filter(index.dependencies()::containsKey).toList();
        if (loaderDependencies.size() > 1) {
            throw new IOException("Modpack " + index.name()
                    + " declares more than one loader dependency: " + loaderDependencies);
        }
        for (String dependency : loaderDependencies) {
            installation = install(loader(dependency), minecraft,
                    index.dependencies().get(dependency), directory, listener);
        }
        List<Path> files = modrinth.installFiles(index, pack, directory, listener, includeOptionalFiles);
        return new ModpackInstallation(installation, index, files);
    }

    /**
     * Validates a local .mrpack file path.
     *
     * @param pack the modpack archive path
     * @return the normalized archive path
     * @throws IOException if the file is missing or not a .mrpack archive
     */
    private static Path localMrpack(Path pack) throws IOException {
        Path file = pack.toAbsolutePath().normalize();
        if (!Files.isRegularFile(file)
                || !file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".mrpack")) {
            throw new IOException("Modpack file not found: " + file);
        }
        return file;
    }

    /**
     * Logs in with Microsoft and saves the account under accounts/microsoft.
     *
     * @param clientId the OAuth2 client ID of the application
     * @param listener receives progress updates during login
     * @return the logged-in account
     * @throws IOException          if the login or save fails
     * @throws InterruptedException if the thread is interrupted
     */
    public MicrosoftAccount loginMicrosoft(String clientId, Consumer<MicrosoftLoginProgress> listener)
            throws IOException, InterruptedException {
        Objects.requireNonNull(clientId, "clientId");
        Objects.requireNonNull(listener, "listener");
        Path directory = cacheDirectory.resolve("accounts/microsoft");
        return loginMicrosoft(clientId, directory, listener);
    }

    /**
     * Logs in with Microsoft and saves the account under the given
     * directory.
     *
     * @param clientId         the OAuth2 client ID of the application
     * @param accountDirectory the directory to save the account under
     * @param listener         receives progress updates during login
     * @return the logged-in account
     * @throws IOException          if the login or save fails
     * @throws InterruptedException if the thread is interrupted
     */
    public MicrosoftAccount loginMicrosoft(String clientId, Path accountDirectory,
                                           Consumer<MicrosoftLoginProgress> listener)
            throws IOException, InterruptedException {
        Objects.requireNonNull(clientId, "clientId");
        Objects.requireNonNull(accountDirectory, "accountDirectory");
        Objects.requireNonNull(listener, "listener");
        MicrosoftAccount account = microsoftLogin.login(clientId, listener);
        Files.createDirectories(accountDirectory);
        account.save(accountDirectory.resolve(account.uuid() + ".json"));
        return account;
    }

    /**
     * Installs an OptiFine version given by an installer jar.
     *
     * @param minecraftVersion the Minecraft version
     * @param installerJar     the OptiFine installer jar path
     * @param gameDirectory    the game directory to install into
     * @return the resulting installation
     * @throws IOException          if an installation step fails
     * @throws InterruptedException if the thread is interrupted
     */
    public Installation installOptiFine(String minecraftVersion, Path installerJar, Path gameDirectory)
            throws IOException, InterruptedException {
        return installOptiFine(minecraftVersion, installerJar, gameDirectory, progress -> {
        });
    }

    /**
     * Installs an OptiFine version given by an installer jar, reporting
     * progress through the listener.
     *
     * @param minecraftVersion the Minecraft version
     * @param installerJar     the OptiFine installer jar path
     * @param gameDirectory    the game directory to install into
     * @param listener         receives progress for each processed file
     * @return the resulting installation
     * @throws IOException          if an installation step fails
     * @throws InterruptedException if the thread is interrupted
     */
    public Installation installOptiFine(String minecraftVersion, Path installerJar, Path gameDirectory,
                                        Consumer<InstallProgress> listener) throws IOException, InterruptedException {
        Objects.requireNonNull(listener, "listener");
        Path directory = gamePath(gameDirectory);
        String minecraft = LoaderCatalog.segment(minecraftVersion);
        Path jar = ThirdPartyInstaller.localJar(installerJar);
        Metadata.Client vanilla = loadVersion(minecraft);
        return installOptiFine(vanilla, jar, directory, listener);
    }

    /**
     * Installs an OptiFine version from an installer jar, using the given
     * vanilla metadata. The installer runs in its own directory under
     * {@code loaders/optifine}.
     *
     * @param vanilla   the vanilla metadata of the Minecraft version
     * @param jar       the OptiFine installer jar
     * @param directory the game directory to install into
     * @param listener  receives progress for each processed file
     * @return the resulting installation
     * @throws IOException          if an installation step fails
     * @throws InterruptedException if the thread is interrupted
     */
    private Installation installOptiFine(Metadata.Client vanilla, Path jar, Path directory,
                                         Consumer<InstallProgress> listener) throws IOException, InterruptedException {
        Path root = cacheDirectory.resolve("loaders/optifine").resolve(vanilla.id())
                .resolve(ArtifactStore.hash(jar, "SHA-256"));
        return installGenerated(vanilla, root, directory, listener,
                repair -> thirdParty.optiFine(root, jar, vanilla, repair));
    }

    /**
     * Installs a generated (Forge/NeoForge/OptiFine) version whose profile
     * comes from running a third-party installer. If the first profile is
     * missing, the installer is re-run in repair mode.
     *
     * @param vanilla       the vanilla metadata of the Minecraft version
     * @param root          the installer root
     * @param gameDirectory the game directory to install into
     * @param listener      receives progress for each processed file
     * @param builder       produces the installer profile (optionally in repair mode)
     * @return the resulting installation
     * @throws IOException          if an installation step fails
     * @throws InterruptedException if the thread is interrupted
     */
    private Installation installGenerated(Metadata.Client vanilla, Path root, Path gameDirectory,
                                          Consumer<InstallProgress> listener, ProfileBuilder builder)
            throws IOException, InterruptedException {
        Path libraries = root.resolve("libraries");
        Metadata.Client profile = builder.prepare(false);
        try {
            return installer.install(LoaderProfiles.merge(vanilla, profile, platform), vanilla, libraries,
                    gameDirectory, listener);
        } catch (Installer.MissingInstallerOutput failure) {
            Metadata.Client repaired = builder.prepare(true);
            return installer.install(LoaderProfiles.merge(vanilla, repaired, platform), vanilla, libraries,
                    gameDirectory, listener);
        }
    }

    /**
     * Loads the metadata of a version by ID, downloading and caching its
     * version JSON. The version must be standalone (no inheritsFrom).
     *
     * @param id the version ID
     * @return the version metadata
     * @throws IOException          if the version is unknown or the metadata is invalid
     * @throws InterruptedException if the thread is interrupted
     */
    private Metadata.Client loadVersion(String id) throws IOException, InterruptedException {
        Objects.requireNonNull(id, "versionId");
        CatalogSnapshot current = snapshot;
        if (current == null) {
            current = refreshCatalog();
        }
        Metadata.Entry entry = current.entries().get(id);
        if (entry == null) {
            throw new IllegalArgumentException("Unknown Minecraft version: " + id);
        }
        Path target = ArtifactStore.resolve(cacheDirectory.resolve("versions"), id + "/" + id + ".json");
        store.ensure(ArtifactStore.download(target, entry.url(), entry.sha1(), null));
        Metadata.Client client = Metadata.read(target, Metadata.Client.class);
        if (!id.equals(client.id())) {
            throw new IOException("Version metadata ID does not match " + id);
        }
        if (client.inheritsFrom() != null) {
            throw new IOException("LiteMC supports standalone vanilla versions: " + id);
        }
        return client;
    }

    /**
     * Refreshes the version manifest from the manifest URL, falls back to
     * the cached manifest file, and caches the manifest in the cache
     * directory.
     *
     * @return the current catalog snapshot
     * @throws IOException          if the manifest cannot be read from anywhere
     * @throws InterruptedException if the thread is interrupted
     */
    private synchronized CatalogSnapshot refreshCatalog() throws IOException, InterruptedException {
        Path file = cacheDirectory.resolve("version-manifest-v2.json");
        try {
            String json = store.readText(manifestUri);
            CatalogSnapshot current = parseCatalog(json);
            ArtifactStore.writeText(file, json);
            snapshot = current;
        } catch (IOException onlineFailure) {
            try {
                snapshot = parseCatalog(Files.readString(file));
            } catch (IOException cachedFailure) {
                Files.deleteIfExists(file);
                onlineFailure.addSuppressed(cachedFailure);
                throw onlineFailure;
            }
        }
        return snapshot;
    }

    /**
     * A function that logs in with Microsoft, used to replace the default.
     */
    @FunctionalInterface
    interface MicrosoftLogin {
        /**
         * Logs in with Microsoft.
         *
         * @param clientId the OAuth2 client ID
         * @param listener receives progress updates
         * @return the logged-in account
         * @throws IOException          if the login fails
         * @throws InterruptedException if the thread is interrupted
         */
        MicrosoftAccount login(String clientId, Consumer<MicrosoftLoginProgress> listener)
                throws IOException, InterruptedException;
    }

    /**
     * Produces a Metadata.Client for a third-party installer. On the first
     * call the installer output may be missing; the catch then re-runs the
     * builder in repair mode.
     */
    @FunctionalInterface
    private interface ProfileBuilder {
        /**
         * Prepares the installer profile for the given mode.
         *
         * @param repair true to re-run the installer even if already installed
         * @return the profile metadata
         * @throws IOException          if the profile cannot be built
         * @throws InterruptedException if the thread is interrupted
         */
        Metadata.Client prepare(boolean repair) throws IOException, InterruptedException;
    }

    /**
     * A cached version catalog snapshot: the version catalog and the
     * manifest entries keyed by version ID.
     *
     * @param catalog the version catalog
     * @param entries the manifest entries
     */
    private record CatalogSnapshot(VersionCatalog catalog, Map<String, Metadata.Entry> entries) {
    }
}
