package io.github.kotykua.litemc;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import static io.github.kotykua.litemc.Metadata.required;

/**
 * Looks up loader versions and profiles from the Fabric, Quilt, Forge,
 * NeoForge, and LiteLoader metadata endpoints, caching responses locally.
 */
final class LoaderCatalog {
    /**
     * The Fabric metadata endpoint.
     */
    private static final String FABRIC = "https://meta.fabricmc.net/v2/versions/loader/";
    /**
     * The Quilt metadata endpoint.
     */
    private static final String QUILT = "https://meta.quiltmc.org/v3/versions/loader/";
    /**
     * The Forge maven endpoint.
     */
    private static final String FORGE = "https://maven.minecraftforge.net/";
    /**
     * The NeoForge maven endpoint.
     */
    private static final String NEOFORGE = "https://maven.neoforged.net/releases/";
    /**
     * The LiteLoader versions endpoint.
     */
    private static final String LITELOADER = "https://dl.liteloader.com/versions/";
    /**
     * Matches Maven version XML elements when parsing maven-metadata.xml.
     */
    private static final Pattern MAVEN_VERSION = Pattern.compile("<version>([A-Za-z0-9._+\\-]+)</version>");
    /**
     * Matches valid version identifiers used as path segments.
     */
    private static final Pattern VERSION = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9._+\\-]{0,127}");

    /**
     * the cache directory holding loader metadata.
     */
    private final Path cache;
    /**
     * the artifact store used for HTTP requests.
     */
    private final ArtifactStore store;
    /**
     * the loader metadata endpoints, keyed by loader.
     */
    private final Map<Loader, URI> endpoints;

    /**
     * Creates a catalog that talks to the public loader endpoints.
     *
     * @param cache the cache directory holding loader metadata
     * @param store the artifact store used for HTTP requests
     */
    LoaderCatalog(Path cache, ArtifactStore store) {
        this(cache, store, Map.of(
                Loader.FABRIC, URI.create(FABRIC), Loader.QUILT, URI.create(QUILT),
                Loader.FORGE, URI.create(FORGE), Loader.NEOFORGE, URI.create(NEOFORGE),
                Loader.LITELOADER, URI.create(LITELOADER)));
    }

    /**
     * Creates a catalog that talks to custom loader endpoints (e.g. mirrors).
     *
     * @param cache     the cache directory holding loader metadata
     * @param store     the artifact store used for HTTP requests
     * @param endpoints the loader endpoints to use
     */
    LoaderCatalog(Path cache, ArtifactStore store, Map<Loader, URI> endpoints) {
        this.cache = cache;
        this.store = store;
        this.endpoints = Map.copyOf(endpoints);
    }

    /**
     * Returns the default public loader endpoints.
     *
     * @return loader endpoints
     */
    static Map<Loader, URI> defaultEndpoints() {
        return Map.of(Loader.FABRIC, URI.create(FABRIC), Loader.QUILT, URI.create(QUILT),
                Loader.FORGE, URI.create(FORGE), Loader.NEOFORGE, URI.create(NEOFORGE),
                Loader.LITELOADER, URI.create(LITELOADER));
    }

    /**
     * Adds LiteLoader release versions from a stream of metadata JSON.
     *
     * @param versions the versions map to fill
     * @param stream   the LiteLoader stream JSON object
     * @throws IOException if parsing fails
     */
    private static void addLiteVersion(Map<String, LiteVersion> versions, JsonObject stream) throws IOException {
        if (stream == null || !stream.has("com.mumfrey:liteloader")) {
            return;
        }
        var releases = stream.getAsJsonObject("com.mumfrey:liteloader");
        if (releases.has("latest")) {
            LiteVersion latest = Metadata.parse(releases.get("latest").toString(), LiteVersion.class, "LiteLoader release");
            versions.put(required(latest.version(), "LiteLoader version"), latest);
        }
    }

    /**
     * Validates cached loader metadata before reusing it, deleting corrupt files.
     *
     * @param key  the cache key
     * @param text the cached text
     * @throws IOException if the cache is corrupted or truncated
     */
    private static void validateCached(String key, String text) throws IOException {
        if (text.isBlank() || text.stripLeading().startsWith("<html")) {
            throw new IOException("Corrupted loader metadata cache: " + key);
        }
        if (key.endsWith(".xml")) {
            if (!text.contains("</metadata>")) {
                throw new IOException("Truncated loader metadata cache: " + key);
            }
        } else {
            Metadata.parse(text, JsonElement.class, "cached loader metadata " + key);
        }
    }

    /**
     * Checks that a version identifier is safe to use as a path segment.
     *
     * @param name the version identifier
     * @return the identifier itself
     * @throws IllegalArgumentException if the identifier is invalid
     */
    static String segment(String name) {
        if (name == null || !VERSION.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid version identifier: " + name);
        }
        return name;
    }

    /**
     * Returns the lower-case directory name for a loader.
     *
     * @param loader the loader
     * @return the directory name
     */
    static String directoryName(Loader loader) {
        return loader.name().toLowerCase(Locale.ROOT);
    }

    /**
     * Returns the maven directory of a loader for the given Minecraft version.
     *
     * @param loader    the loader
     * @param minecraft the Minecraft version
     * @return the maven directory
     */
    private static String mavenDirectory(Loader loader, String minecraft) {
        if (loader == Loader.FORGE) {
            return "net/minecraftforge/forge";
        }
        return minecraft.equals("1.20.1") ? "net/neoforged/forge" : "net/neoforged/neoforge";
    }

    /**
     * Lists known loader versions for the given Minecraft version and loader.
     * Fabric and Quilt versions come from the latest versions JSON; Forge and
     * NeoForge versions come from maven-metadata.xml; LiteLoader versions come
     * from its own versions catalog.
     *
     * @param loader    the loader
     * @param minecraft the Minecraft version
     * @return the loader versions, newest first
     * @throws IOException          if the metadata request fails
     * @throws InterruptedException if the thread is interrupted
     */
    List<String> versions(Loader loader, String minecraft) throws IOException, InterruptedException {
        segment(minecraft);
        return switch (loader) {
            case FABRIC, QUILT -> {
                String json = cachedOrRemote(loader.name() + "/" + minecraft + "/versions.json",
                        endpoint(loader).resolve(minecraft), true);
                var entries = Metadata.parse(json, LoaderEntry[].class, loader + " versions");
                var versions = new ArrayList<String>();
                for (LoaderEntry entry : entries) {
                    versions.add(required(required(entry.loader(), "loader entry").version(), "loader version"));
                }
                yield List.copyOf(versions);
            }
            case FORGE, NEOFORGE -> mavenVersions(loader, minecraft);
            case LITELOADER -> List.copyOf(liteVersions(minecraft).keySet());
        };
    }

    /**
     * Lists Forge/NeoForge versions for a Minecraft version by parsing
     * maven-metadata.xml and filtering by version prefix.
     *
     * @param loader    the loader
     * @param minecraft the Minecraft version
     * @return the versions, newest first
     * @throws IOException          if the metadata request fails
     * @throws InterruptedException if the thread is interrupted
     */
    private List<String> mavenVersions(Loader loader, String minecraft) throws IOException, InterruptedException {
        URI repository = endpoint(loader);
        String mavenPath = mavenDirectory(loader, minecraft);
        String metadata = cachedOrRemote(loader.name() + "/" + mavenPath + "/maven-metadata.xml",
                repository.resolve(mavenPath + "/maven-metadata.xml"), true);
        String prefix = minecraft + "-";
        if (loader == Loader.NEOFORGE && !minecraft.equals("1.20.1")) {
            if (!minecraft.matches("[0-9]+\\.[0-9]+(?:\\.[0-9]+)?")) {
                return List.of();
            }
            String neoVersion = minecraft.startsWith("1.") ? minecraft.substring(2) : minecraft;
            int requiredDots = minecraft.startsWith("1.") ? 1 : 2;
            if (neoVersion.chars().filter(character -> character == '.').count() < requiredDots) {
                neoVersion += ".0";
            }
            prefix = neoVersion + ".";
        }
        String filter = prefix;
        var versions = MAVEN_VERSION.matcher(metadata).results().map(match -> match.group(1))
                .filter(version -> version.startsWith(filter)).toList();
        var newestFirst = new ArrayList<String>(versions.size());
        for (int i = versions.size() - 1; i >= 0; i--) {
            String version = versions.get(i);
            newestFirst.add(loader == Loader.FORGE || minecraft.equals("1.20.1")
                    ? version.substring(filter.length()) : version);
        }
        return List.copyOf(newestFirst);
    }

    /**
     * Reads and parses the profile JSON of a loader version for the given
     * Minecraft version. LiteLoader profiles are built from its own catalog.
     *
     * @param loader    the loader
     * @param minecraft the Minecraft version
     * @param version   the loader version
     * @param libraries the libraries directory
     * @return the loader profile metadata
     * @throws IOException          if the profile cannot be fetched or parsed
     * @throws InterruptedException if the thread is interrupted
     */
    Metadata.Client profile(Loader loader, String minecraft, String version, Path libraries)
            throws IOException, InterruptedException {
        if (loader == Loader.LITELOADER) {
            return liteProfile(minecraft, version, libraries);
        }
        String json = cachedOrRemote(loader.name() + "/" + minecraft + "/" + version + ".json",
                endpoint(loader).resolve(minecraft + "/" + version + "/profile/json"), false);
        return Metadata.parse(json, Metadata.Client.class, loader + " profile");
    }

    /**
     * Downloads (or returns from cache) the installer jar of a Forge or
     * NeoForge version.
     *
     * @param loader    the loader
     * @param minecraft the Minecraft version
     * @param version   the loader version
     * @return the installer jar path
     * @throws IOException          if the download fails
     * @throws InterruptedException if the thread is interrupted
     */
    Path installer(Loader loader, String minecraft, String version) throws IOException, InterruptedException {
        String versionOnMaven = version;
        if (loader == Loader.FORGE || minecraft.equals("1.20.1")) {
            String prefix = minecraft + "-";
            if (!version.startsWith(prefix)) {
                versionOnMaven = prefix + version;
            }
        }
        String directory = mavenDirectory(loader, minecraft);
        String artifact = directory.substring(directory.lastIndexOf('/') + 1);
        String file = artifact + "-" + versionOnMaven + "-installer.jar";
        String relative = directory + "/" + versionOnMaven + "/" + file;
        Path target = ArtifactStore.resolve(cache.resolve("installers"), relative);
        var download = ArtifactStore.artifact(target, endpoint(loader).resolve(relative).toString(), null, null);
        store.ensureMaven(download);
        return target;
    }

    /**
     * Builds a standalone LiteLoader profile from the LiteLoader catalog:
     * its jar, dependencies, and tweak class.
     *
     * @param minecraft the Minecraft version
     * @param version   the LiteLoader version
     * @param libraries the libraries directory
     * @return the LiteLoader profile metadata
     * @throws IOException          if the profile cannot be built
     * @throws InterruptedException if the thread is interrupted
     */
    private Metadata.Client liteProfile(String minecraft, String version, Path libraries)
            throws IOException, InterruptedException {
        LiteVersion release = liteVersions(minecraft).get(version);
        if (release == null) {
            throw new IllegalArgumentException("Unknown LiteLoader version " + version + " for Minecraft " + minecraft);
        }
        String coordinate = "com.mumfrey:liteloader:" + version;
        String libraryPath = MavenArtifact.parse(coordinate).path();
        Path jar = ArtifactStore.resolve(libraries, libraryPath);
        String upstreamVersion = "SNAPSHOT".equals(release.stream()) ? version : minecraft;
        String upstreamPath = "com/mumfrey/liteloader/" + segment(upstreamVersion) + "/" + segment(release.file());
        String md5 = required(release.md5(), "LiteLoader checksum");
        if (!md5.matches("[a-fA-F0-9]{32}")) {
            throw new IOException("Invalid LiteLoader checksum");
        }
        store.ensureLiteLoader(ArtifactStore.artifact(jar, endpoint(Loader.LITELOADER).resolve(upstreamPath).toString(), md5, null));

        var dependencies = new ArrayList<Metadata.Library>();
        for (Metadata.Library dependency : required(release.libraries(), "LiteLoader dependencies")) {
            String url = dependency.url();
            if (dependency.name().startsWith("org.ow2.asm:")) {
                url = "https://repo.maven.apache.org/maven2/";
            } else if (url != null && url.startsWith("http://")) {
                url = "https://" + url.substring("http://".length());
            }
            dependencies.add(new Metadata.Library(dependency.name(), dependency.downloads(), dependency.rules(),
                    dependency.natives(), dependency.extract(), url, dependency.sha1(), dependency.size()));
        }
        var artifact = new Metadata.FileEntry("", libraryPath, ArtifactStore.hash(jar, "SHA-1"), Files.size(jar), null);
        dependencies.add(new Metadata.Library(coordinate, new Metadata.LibraryDownloads(artifact, null),
                null, null, null, null, null, null));
        var arguments = new Metadata.Arguments(null, List.of(new JsonPrimitive("--tweakClass"),
                new JsonPrimitive(required(release.tweakClass(), "LiteLoader tweak class"))));
        return new Metadata.Client(minecraft + "-liteloader-" + version, "release",
                "net.minecraft.launchwrapper.Launch", null, null, dependencies, null, null, arguments, null, minecraft);
    }

    /**
     * Reads and caches LiteLoader versions for the given Minecraft version.
     *
     * @param minecraft the Minecraft version
     * @return LiteLoader versions keyed by version string
     * @throws IOException          if the catalog request fails
     * @throws InterruptedException if the thread is interrupted
     */
    private Map<String, LiteVersion> liteVersions(String minecraft) throws IOException, InterruptedException {
        String json = cachedOrRemote("LITELOADER/versions.json", endpoint(Loader.LITELOADER).resolve("versions.json"), false);
        var catalog = Metadata.parse(json, LiteCatalog.class, "LiteLoader catalog");
        LiteGame game = required(catalog.versions(), "LiteLoader game versions").get(minecraft);
        Map<String, LiteVersion> result = new LinkedHashMap<>();
        if (game != null) {
            addLiteVersion(result, game.artefacts());
            addLiteVersion(result, game.snapshots());
        }
        return result;
    }

    /**
     * Returns loader metadata from cache if present and valid, otherwise
     * downloads it. A cached copy is used as a fallback when the download
     * fails.
     *
     * @param key     the cache key
     * @param url     the download URL
     * @param refresh whether to skip the cache and download
     * @return the metadata text
     * @throws IOException          if neither cache nor download is usable
     * @throws InterruptedException if the thread is interrupted
     */
    private String cachedOrRemote(String key, URI url, boolean refresh)
            throws IOException, InterruptedException {
        Path path = ArtifactStore.resolve(cache.resolve("metadata"), key);
        if (!refresh && Files.isRegularFile(path)) {
            try {
                String cached = Files.readString(path);
                validateCached(key, cached);
                return cached;
            } catch (IOException corrupted) {
                Files.deleteIfExists(path);
            }
        }
        try {
            String text = store.readText(url);
            if (text.isBlank() || text.stripLeading().startsWith("<html")) {
                throw new IOException("Invalid loader metadata from " + url);
            }
            validateCached(key, text);
            ArtifactStore.writeText(path, text);
            return text;
        } catch (IOException failure) {
            if (Files.isRegularFile(path)) {
                try {
                    String cached = Files.readString(path);
                    validateCached(key, cached);
                    return cached;
                } catch (IOException corrupted) {
                    Files.deleteIfExists(path);
                }
            }
            throw failure;
        }
    }

    /**
     * Returns the endpoint of a loader, or throws if none is configured.
     *
     * @param loader the loader
     * @return the endpoint URI
     * @throws IllegalArgumentException if the loader has no endpoint
     */
    private URI endpoint(Loader loader) {
        URI endpoint = endpoints.get(loader);
        if (endpoint == null) {
            throw new IllegalArgumentException("No endpoint configured for " + loader);
        }
        return endpoint;
    }

    /**
     * A loader entry parsed from Fabric/Quilt versions JSON.
     *
     * @param loader the release information
     */
    private record LoaderEntry(LoaderRelease loader) {
    }

    /**
     * The release block of a loader entry.
     *
     * @param version the loader version
     */
    private record LoaderRelease(String version) {
    }

    /**
     * The LiteLoader catalog root.
     *
     * @param versions game versions keyed by Minecraft version
     */
    private record LiteCatalog(Map<String, LiteGame> versions) {
    }

    /**
     * A LiteLoader game version block.
     *
     * @param artefacts releases
     * @param snapshots snapshots
     */
    private record LiteGame(JsonObject artefacts, JsonObject snapshots) {
    }

    /**
     * A LiteLoader release version.
     *
     * @param version    the version string
     * @param file       the archive file name
     * @param md5        the md5 checksum
     * @param stream     the release stream
     * @param tweakClass the tweak class
     * @param libraries  the dependency libraries
     */
    private record LiteVersion(String version, String file, String md5, String stream, String tweakClass,
                               List<Metadata.Library> libraries) {
    }
}
