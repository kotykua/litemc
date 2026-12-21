package io.github.kotykua.litemc;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/** Entry point for installing and launching vanilla and modded Minecraft Java Edition clients. */
public final class MinecraftLauncher {
    private static final URI MANIFEST = URI.create("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json");
    private static final URI OBJECTS = URI.create("https://resources.download.minecraft.net/");

    private final Path cacheDirectory;
    private final URI manifestUri;
    private final ArtifactStore store;
    private final Installer installer;
    private final Platform platform;
    private final LoaderCatalog loaders;
    private final OptiFineCatalog optiFine;
    private final ModrinthCatalog modrinth;
    private final ThirdPartyInstaller thirdParty;
    private final JdkCatalog jdkCatalog;
    private final JdkInstaller jdkInstaller;
    private volatile CatalogSnapshot snapshot;
    volatile MicrosoftLogin microsoftLogin = MicrosoftAccount::login;

    @FunctionalInterface
    interface MicrosoftLogin {
        MicrosoftAccount login(String clientId, Consumer<MicrosoftLoginProgress> listener)
                throws IOException, InterruptedException;
    }

    /** Creates a launcher with a cache of verified files that can be shared by several game directories. */
    public MinecraftLauncher(Path cacheDirectory) {
        this(cacheDirectory, MANIFEST, OBJECTS, Platform.current(),
                LoaderCatalog.defaultEndpoints(), OptiFineCatalog.BMCLAPI,
                URI.create(JdkCatalog.ADOPTIUM_LATEST), ModrinthCatalog.API);
    }

    /** Creates a launcher; {@code adoptiumApi} lets tests point the Temurin catalog at a local stub. */
    MinecraftLauncher(Path cacheDirectory, URI manifestUri, URI assetsUri, Platform platform,
                      Map<Loader, URI> loaderEndpoints, URI optiFineApi, URI adoptiumApi, URI modrinthApi) {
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
    }

    MinecraftLauncher(Path cacheDirectory, URI manifestUri, URI assetsUri, Platform platform) {
        this(cacheDirectory, manifestUri, assetsUri, platform, LoaderCatalog.defaultEndpoints(),
                OptiFineCatalog.BMCLAPI, URI.create(JdkCatalog.ADOPTIUM_LATEST), ModrinthCatalog.API);
    }

    MinecraftLauncher(Path cacheDirectory, URI manifestUri, URI assetsUri, Platform platform,
                      Map<Loader, URI> loaderEndpoints, URI optiFineApi) {
        this(cacheDirectory, manifestUri, assetsUri, platform, loaderEndpoints, optiFineApi,
                URI.create(JdkCatalog.ADOPTIUM_LATEST), ModrinthCatalog.API);
    }

    /** Refreshes Mojang's version catalog and falls back to the local copy if the request fails. */
    public VersionCatalog versions() throws IOException, InterruptedException {
        return refreshCatalog().catalog();
    }

    /** Resolves the Java requirement without downloading the client or its assets. */
    public VersionInfo versionInfo(String versionId) throws IOException, InterruptedException {
        return installer.info(loadVersion(versionId));
    }

    /**
     * Downloads and installs the default Eclipse Temurin JDK for the current platform into the cache
     * directory and returns the JDK home directory (the one containing {@code bin/java}).
     */
    public Path installJdk() throws IOException, InterruptedException {
        return installJdk(17);
    }

    /**
     * Downloads and installs the Eclipse Temurin JDK of the given major version (e.g. 17) for the
     * current platform into the cache directory and returns the JDK home directory.
     */
    public Path installJdk(int majorVersion) throws IOException, InterruptedException {
        JdkCatalog.JdkAsset asset = jdkCatalog.latest(majorVersion, platform);
        return jdkInstaller.install(asset);
    }

    /**
     * Downloads and installs the Eclipse Temurin JDK required by the given Minecraft version
     * (derived from {@link VersionInfo#javaMajorVersion()}) into the cache directory and returns
     * the JDK home directory (the one containing {@code bin/java}).
     */
    public Path installJdkFor(String versionId) throws IOException, InterruptedException {
        Objects.requireNonNull(versionId, "versionId");
        return installJdk(versionInfo(versionId).javaMajorVersion());
    }

    public Installation install(String versionId, Path gameDirectory) throws IOException, InterruptedException {
        return install(versionId, gameDirectory, progress -> {});
    }

    /** Installs or repairs a version. The listener is called on the caller's thread. */
    public Installation install(String versionId, Path gameDirectory, Consumer<InstallProgress> listener)
            throws IOException, InterruptedException {
        return installer.install(loadVersion(versionId), gamePath(gameDirectory), Objects.requireNonNull(listener, "listener"));
    }

    /** Lists loader versions advertised for the exact Minecraft version. */
    public List<String> loaderVersions(Loader loader, String minecraftVersion) throws IOException, InterruptedException {
        return loaders.versions(Objects.requireNonNull(loader, "loader"), minecraftVersion);
    }

    public Installation install(Loader loader, String minecraftVersion, String loaderVersion, Path gameDirectory)
            throws IOException, InterruptedException {
        return install(loader, minecraftVersion, loaderVersion, gameDirectory, progress -> {});
    }

    /** Installs a loader on top of the selected standalone Minecraft version. */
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

    /** Lists all OptiFine releases and previews advertised by BMCLAPI. */
    public List<OptiFineVersion> optiFineVersions() throws IOException, InterruptedException {
        return optiFine.versions();
    }

    /** Lists the OptiFine builds advertised for an exact Minecraft version. */
    public List<OptiFineVersion> optiFineVersions(String minecraftVersion) throws IOException, InterruptedException {
        return optiFine.versions(minecraftVersion);
    }

    public Installation installOptiFine(OptiFineVersion version, Path gameDirectory)
            throws IOException, InterruptedException {
        return installOptiFine(version, gameDirectory, progress -> {});
    }

    /** Downloads the chosen OptiFine build through BMCLAPI and prepares its standalone profile. */
    public Installation installOptiFine(OptiFineVersion version, Path gameDirectory, Consumer<InstallProgress> listener)
            throws IOException, InterruptedException {
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(listener, "listener");
        Path directory = gamePath(gameDirectory);
        Metadata.Client vanilla = loadVersion(LoaderCatalog.segment(version.minecraftVersion()));
        Path jar = optiFine.installer(version);
        return installOptiFine(vanilla, jar, directory, listener);
    }

    /** Lists Modrinth projects of a category: mod, resourcepack, datapack, shader or modpack. */
    public List<ModrinthProject> modrinthProjects(String category) throws IOException, InterruptedException {
        return modrinth.projects(ModrinthCatalog.requireCategory(category));
    }

    /** Lists the Modrinth versions of a project that support an exact Minecraft version. */
    public List<ModrinthVersion> modrinthVersions(String projectSlug, String minecraftVersion)
            throws IOException, InterruptedException {
        Objects.requireNonNull(projectSlug, "projectSlug");
        Objects.requireNonNull(minecraftVersion, "minecraftVersion");
        return modrinth.versions(projectSlug, minecraftVersion);
    }

    /**
     * Downloads the latest release version of a Modrinth project for an exact Minecraft version into
     * the game directory: mods go to {@code mods/}, resource packs to {@code resourcepacks/},
     * data packs to {@code datapacks/}, shaders to {@code shaderpacks/}, modpacks to {@code modpacks/}.
     * Returns the downloaded files.
     */
    public List<Path> installModrinth(String category, String projectSlug, String minecraftVersion,
                                      Path gameDirectory)
            throws IOException, InterruptedException {
        return installModrinth(category, projectSlug, minecraftVersion, gameDirectory, progress -> {});
    }

    /**
     * Downloads the latest release version of a Modrinth project for an exact Minecraft version
     * into the game directory, reporting progress per downloaded file.
     */
    public List<Path> installModrinth(String category, String projectSlug, String minecraftVersion,
                                      Path gameDirectory, Consumer<InstallProgress> listener)
            throws IOException, InterruptedException {
        Objects.requireNonNull(listener, "listener");
        Path directory = gamePath(gameDirectory);
        String validCategory = ModrinthCatalog.requireCategory(category);
        List<ModrinthVersion> versions = modrinthVersions(projectSlug, minecraftVersion);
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
     * Logs into a Microsoft account interactively: the user signs in in a browser, after which
     * the account can be used to launch clients online via {@link Installation#launch(LaunchOptions, MicrosoftAccount)}.
     * The account is saved to {@code cache/accounts/microsoft/&lt;uuid&gt;.json}.
     */
    public MicrosoftAccount loginMicrosoft(String clientId, Consumer<MicrosoftLoginProgress> listener)
            throws IOException, InterruptedException {
        Objects.requireNonNull(clientId, "clientId");
        Objects.requireNonNull(listener, "listener");
        Path directory = cacheDirectory.resolve("accounts/microsoft");
        return loginMicrosoft(clientId, directory, listener);
    }

    /**
     * Logs into a Microsoft account interactively and saves it under {@code accountDirectory}.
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

    /** Runs a local OptiFine installer and prepares its standalone profile. */
    public Installation installOptiFine(String minecraftVersion, Path installerJar, Path gameDirectory)
            throws IOException, InterruptedException {
        return installOptiFine(minecraftVersion, installerJar, gameDirectory, progress -> {});
    }

    public Installation installOptiFine(String minecraftVersion, Path installerJar, Path gameDirectory,
                                       Consumer<InstallProgress> listener) throws IOException, InterruptedException {
        Objects.requireNonNull(listener, "listener");
        Path directory = gamePath(gameDirectory);
        String minecraft = LoaderCatalog.segment(minecraftVersion);
        Path jar = ThirdPartyInstaller.localJar(installerJar);
        Metadata.Client vanilla = loadVersion(minecraft);
        return installOptiFine(vanilla, jar, directory, listener);
    }

    private Installation installOptiFine(Metadata.Client vanilla, Path jar, Path directory,
                                         Consumer<InstallProgress> listener) throws IOException, InterruptedException {
        Path root = cacheDirectory.resolve("loaders/optifine").resolve(vanilla.id())
                .resolve(ArtifactStore.hash(jar, "SHA-256"));
        return installGenerated(vanilla, root, directory, listener,
                repair -> thirdParty.optiFine(root, jar, vanilla, repair));
    }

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

    private static Path gamePath(Path directory) {
        return Objects.requireNonNull(directory, "gameDirectory").toAbsolutePath().normalize();
    }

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
                // Пошкоджену локальну копію маніфесту видаляємо, щоб наступний виклик завантажив свіжу.
                Files.deleteIfExists(file);
                onlineFailure.addSuppressed(cachedFailure);
                throw onlineFailure;
            }
        }
        return snapshot;
    }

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

    private record CatalogSnapshot(VersionCatalog catalog, Map<String, Metadata.Entry> entries) {}

    @FunctionalInterface
    private interface ProfileBuilder {
        Metadata.Client prepare(boolean repair) throws IOException, InterruptedException;
    }
}
