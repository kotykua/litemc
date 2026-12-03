package io.github.kotykua.litemc;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import static io.github.kotykua.litemc.Metadata.required;

final class Installer {
    private static final int PARALLEL_DOWNLOADS = 16;

    private final Path cache;
    private final ArtifactStore store;
    private final URI assetsUri;
    private final Platform platform;

    Installer(Path cache, ArtifactStore store, URI assetsUri, Platform platform) {
        this.cache = cache;
        this.store = store;
        this.assetsUri = assetsUri;
        this.platform = platform;
    }

    VersionInfo info(Metadata.Client client) throws IOException {
        int java = client.javaVersion() == null ? 8 : client.javaVersion().majorVersion();
        if (java < 1) {
            throw new IOException("Invalid Java version for Minecraft " + client.id());
        }
        return new VersionInfo(client.id(), required(client.type(), "version type"), java);
    }

    Installation install(Metadata.Client client, Path gameDirectory, Consumer<InstallProgress> listener)
            throws IOException, InterruptedException {
        return install(client, client, cache.resolve("libraries"), gameDirectory, listener);
    }

    Installation install(Metadata.Client client, Metadata.Client vanilla, Path libraries,
                         Path gameDirectory, Consumer<InstallProgress> listener)
            throws IOException, InterruptedException {
        VersionInfo info = info(client);
        required(client.mainClass(), "main class");
        Path assets = cache.resolve("assets");
        Map<Path, ArtifactStore.Download> downloads = new LinkedHashMap<>();
        var classpath = new LinkedHashSet<Path>();
        var natives = new ArrayList<Installation.NativeArchive>();

        for (Metadata.Library library : required(client.libraries(), "libraries")) {
            if (!platform.allows(library.rules(), Map.of())) {
                continue;
            }
            Metadata.LibraryDownloads entries = library.downloads();
            if (entries == null) {
                classpath.add(addMavenLibrary(downloads, libraries, library));
                continue;
            }
            if (entries.artifact() != null) {
                classpath.add(addLibrary(downloads, libraries, entries.artifact()));
            }
            String classifier = library.natives() == null ? null : library.natives().get(platform.name());
            if (classifier != null) {
                String key = classifier.replace("${arch}", platform.bits());
                var classifiers = required(entries.classifiers(), library.name() + " native classifiers");
                Path archive = addLibrary(downloads, libraries, required(classifiers.get(key), library.name() + ":" + key));
                List<String> excluded = library.extract() == null || library.extract().exclude() == null
                        ? List.of() : List.copyOf(library.extract().exclude());
                natives.add(new Installation.NativeArchive(archive, excluded));
            }
        }

        var clientJar = clientJar(vanilla);
        Path runtimeJar = clientJar.target();
        if (!libraries.equals(cache.resolve("libraries"))) {
            String id = client.id();
            // Forge's bootstrap filters the original client by the installed profile's JAR name.
            runtimeJar = ArtifactStore.resolve(libraries.getParent().resolve("versions"), id + "/" + id + ".jar");
        }
        add(downloads, clientJar);
        classpath.add(runtimeJar);

        Path loggingFile = null;
        Metadata.Logging logging = client.logging() == null ? null : client.logging().get("client");
        if (logging != null) {
            Metadata.FileEntry file = required(logging.file(), "logging download");
            required(logging.argument(), "logging argument");
            loggingFile = ArtifactStore.resolve(assets.resolve("log_configs"), file.id());
            add(downloads, download(loggingFile, file));
        }

        Metadata.AssetIndex index = required(client.assetIndex(), "asset index");
        Path indexFile = ArtifactStore.resolve(assets.resolve("indexes"), required(index.id(), "asset index ID") + ".json");
        store.ensure(ArtifactStore.download(indexFile, index.url(), index.sha1(), index.size()));
        Metadata.Assets objects = Metadata.read(indexFile, Metadata.Assets.class);
        Path virtualAssets = objects.virtual() ? ArtifactStore.resolve(assets.resolve("virtual"), index.id()) : null;
        Path resources = objects.map_to_resources() ? gameDirectory.resolve("resources") : null;
        var mirrors = new ArrayList<AssetMirror>();
        for (var entry : required(objects.objects(), "asset objects").entrySet()) {
            Metadata.Asset object = entry.getValue();
            String hash = object.hash();
            if (hash == null || !hash.matches("[0-9a-f]{40}")) {
                throw new IOException("Invalid asset checksum for " + entry.getKey());
            }
            String relative = hash.substring(0, 2) + "/" + hash;
            var asset = ArtifactStore.download(assets.resolve("objects").resolve(relative),
                    assetsUri.resolve(relative).toString(), hash, object.size());
            add(downloads, asset);
            if (virtualAssets != null) {
                mirrors.add(new AssetMirror(asset, ArtifactStore.resolve(virtualAssets, entry.getKey())));
            }
            if (resources != null) {
                mirrors.add(new AssetMirror(asset, ArtifactStore.resolve(resources, entry.getKey())));
            }
        }

        Files.createDirectories(gameDirectory);
        fetchAll(downloads.values(), downloads.size(), listener);
        if (!runtimeJar.equals(clientJar.target())) {
            ArtifactStore.mirror(clientJar, runtimeJar);
        }
        for (AssetMirror mirror : mirrors) {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            ArtifactStore.mirror(mirror.download(), mirror.target());
        }

        Path gameAssets = virtualAssets != null ? virtualAssets : resources != null ? resources : assets;
        var layout = new Installation.Layout(gameDirectory, libraries, assets, gameAssets, cache.resolve("natives"),
                loggingFile, List.copyOf(classpath), List.copyOf(natives));
        return new Installation(info, client, platform, layout);
    }

    ArtifactStore.Download clientJar(Metadata.Client client) throws IOException {
        String id = client.id();
        Path target = ArtifactStore.resolve(cache.resolve("versions"), id + "/" + id + ".jar");
        var file = required(required(client.downloads(), "version downloads").get("client"), "client download");
        return download(target, file);
    }

    private static ArtifactStore.Download download(Path target, Metadata.FileEntry file) throws IOException {
        return ArtifactStore.download(target, file.url(), file.sha1(), file.size());
    }

    private static Path addLibrary(Map<Path, ArtifactStore.Download> downloads, Path libraries, Metadata.FileEntry file)
            throws IOException {
        Path target = ArtifactStore.resolve(libraries, file.path());
        if (file.url() == null || file.url().isBlank()) {
            var local = new ArtifactStore.Download(target, null, file.sha1(), file.size());
            if (!ArtifactStore.matches(target, local)) {
                throw new MissingInstallerOutput(target);
            }
        } else {
            add(downloads, download(target, file));
        }
        return target;
    }

    private static Path addMavenLibrary(Map<Path, ArtifactStore.Download> downloads, Path libraries,
                                        Metadata.Library library) throws IOException {
        MavenArtifact coordinate = MavenArtifact.parse(library.name());
        String path = coordinate.path();
        Path target = ArtifactStore.resolve(libraries, path);
        String repository = library.url();
        if (repository == null) {
            if (Files.isRegularFile(target)) {
                return target;
            }
            if ("optifine".equalsIgnoreCase(coordinate.group())) {
                throw new MissingInstallerOutput(target);
            }
            repository = "https://libraries.minecraft.net/";
        }
        if (!repository.endsWith("/")) {
            repository += "/";
        }
        String url = repository + path;
        add(downloads, ArtifactStore.artifact(target, url, library.sha1(), library.size()));
        return target;
    }

    private static void add(Map<Path, ArtifactStore.Download> downloads, ArtifactStore.Download file) throws IOException {
        ArtifactStore.Download previous = downloads.putIfAbsent(file.target(), file);
        if (previous != null && !previous.equals(file)) {
            throw new IOException("Conflicting metadata for " + file.target());
        }
    }

    private void fetchAll(Iterable<ArtifactStore.Download> downloads, int total, Consumer<InstallProgress> listener)
            throws IOException, InterruptedException {
        var executor = Executors.newFixedThreadPool(PARALLEL_DOWNLOADS);
        try {
            var completed = new ExecutorCompletionService<FetchResult>(executor);
            for (ArtifactStore.Download download : downloads) {
                completed.submit(() -> new FetchResult(download.target(), store.ensureMaven(download)));
            }
            for (int i = 1; i <= total; i++) {
                FetchResult result = completed.take().get();
                listener.accept(new InstallProgress(i, total, result.path(), result.downloaded()));
            }
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof IOException failure) {
                throw failure;
            }
            throw new IOException("Failed to prepare Minecraft files", cause);
        } finally {
            executor.shutdownNow();
        }
    }

    private record FetchResult(Path path, boolean downloaded) {}
    private record AssetMirror(ArtifactStore.Download download, Path target) {}

    static final class MissingInstallerOutput extends IOException {
        MissingInstallerOutput(Path file) {
            super("The loader installer did not produce " + file);
        }
    }
}
