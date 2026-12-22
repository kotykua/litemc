package io.github.kotykua.litemc;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarFile;

final class OptiFineCatalog {
    static final URI BMCLAPI = URI.create("https://bmclapi2.bangbang93.com/optifine/");

    private final Path cache;
    private final ArtifactStore store;
    private final URI api;

    OptiFineCatalog(Path cache, ArtifactStore store, URI api) {
        this.cache = cache;
        this.store = store;
        this.api = api;
    }

    private static void verifyInstaller(Path file, HttpResponse<Path> response) throws IOException {
        String actualHash = ArtifactStore.hash(file, "SHA-1");
        boolean checksumFound = false;
        for (var stage = response; stage != null; stage = stage.previousResponse().orElse(null)) {
            String sha1 = stage.headers().firstValue("X-BMCLAPI-Hash").orElse(null);
            if (sha1 != null) {
                if (!sha1.matches("[0-9a-fA-F]{40}") || !sha1.equalsIgnoreCase(actualHash)) {
                    throw new IOException("BMCLAPI OptiFine installer does not match the download checksum");
                }
                checksumFound = true;
            }
        }
        if (!checksumFound) {
            throw new IOException("BMCLAPI did not provide a checksum for the OptiFine installer");
        }
        try (var jar = new JarFile(file.toFile())) {
            var installer = jar.getJarEntry("optifine/Installer.class");
            if (installer == null || installer.getSize() == 0) {
                throw new IOException("BMCLAPI download does not contain the OptiFine installer");
            }
        }
    }

    List<OptiFineVersion> versions() throws IOException, InterruptedException {
        return readVersions("versionList");
    }

    List<OptiFineVersion> versions(String minecraftVersion) throws IOException, InterruptedException {
        return readVersions(LoaderCatalog.segment(minecraftVersion));
    }

    private List<OptiFineVersion> readVersions(String route) throws IOException, InterruptedException {
        URI url = api.resolve(route);
        Entry[] entries = Metadata.parse(store.readText(url), Entry[].class, url.toString());
        var versions = new ArrayList<OptiFineVersion>(entries.length);
        for (Entry entry : entries) {
            if (entry == null) {
                throw new IOException("BMCLAPI returned an empty OptiFine entry");
            }
            try {
                versions.add(new OptiFineVersion(LoaderCatalog.segment(entry.mcversion()),
                        LoaderCatalog.segment(entry.type()), LoaderCatalog.segment(entry.patch()),
                        entry.filename(), entry.forge()));
            } catch (IllegalArgumentException failure) {
                throw new IOException("Invalid OptiFine build in BMCLAPI catalog", failure);
            }
        }
        return List.copyOf(versions);
    }

    Path installer(OptiFineVersion version) throws IOException, InterruptedException {
        String route = LoaderCatalog.segment(version.minecraftVersion()) + "/"
                + LoaderCatalog.segment(version.type()) + "/" + LoaderCatalog.segment(version.patch());
        Path directory = ArtifactStore.resolve(cache.resolve("installers/optifine"), route);
        Path jar = directory.resolve("installer.jar");
        Path hashFile = directory.resolve("installer.sha256");

        if (Files.isRegularFile(jar) && Files.isRegularFile(hashFile) && Files.size(hashFile) == 64) {
            String cachedHash = new String(Files.readAllBytes(hashFile), StandardCharsets.US_ASCII);
            if (cachedHash.equals(ArtifactStore.hash(jar, "SHA-256"))) {
                return jar;
            }
        }

        var download = ArtifactStore.artifact(jar, api.resolve(route).toString(), null, null);
        store.fetch(download, OptiFineCatalog::verifyInstaller);
        ArtifactStore.writeText(hashFile, ArtifactStore.hash(jar, "SHA-256"));
        return jar;
    }

    private record Entry(String mcversion, String type, String patch, String filename, String forge) {
    }
}
