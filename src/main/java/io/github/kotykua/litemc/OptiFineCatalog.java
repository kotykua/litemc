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

/**
 * Accesses OptiFine versions through the BMCLAPI mirror: listing builds
 * and downloading verified installer jars.
 */
final class OptiFineCatalog {
    /**
     * The BMCLAPI OptiFine endpoint.
     */
    static final URI BMCLAPI = URI.create("https://bmclapi2.bangbang93.com/optifine/");

    /**
     * the cache directory holding OptiFine installers.
     */
    private final Path cache;
    /**
     * the artifact store used for downloads.
     */
    private final ArtifactStore store;
    /**
     * the BMCLAPI base URI.
     */
    private final URI api;

    /**
     * Creates a catalog that talks to a BMCLAPI-style endpoint.
     *
     * @param cache the cache directory holding OptiFine installers
     * @param store the artifact store used for HTTP requests
     * @param api   the API endpoint
     */
    OptiFineCatalog(Path cache, ArtifactStore store, URI api) {
        this.cache = cache;
        this.store = store;
        this.api = api;
    }

    /**
     * Verifies a downloaded OptiFine installer against the response
     * checksum header and checks that it actually contains the installer.
     *
     * @param file     the downloaded installer file
     * @param response the response that produced it
     * @throws IOException if the checksum header is missing or mismatching,
     *                     or the jar does not contain {@code optifine/Installer.class}
     */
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

    /**
     * Lists all OptiFine builds from the catalog.
     *
     * @return all versions
     * @throws IOException          if the catalog request fails
     * @throws InterruptedException if the thread is interrupted
     */
    List<OptiFineVersion> versions() throws IOException, InterruptedException {
        return readVersions("versionList");
    }

    /**
     * Lists OptiFine builds for the given Minecraft version.
     *
     * @param minecraftVersion the Minecraft version
     * @return the builds for the version
     * @throws IOException          if the catalog request fails
     * @throws InterruptedException if the thread is interrupted
     */
    List<OptiFineVersion> versions(String minecraftVersion) throws IOException, InterruptedException {
        return readVersions(LoaderCatalog.segment(minecraftVersion));
    }

    /**
     * Reads and parses a catalog route into version entries, rejecting any
     * build that cannot be turned into a version descriptor.
     *
     * @param route the catalog route
     * @return the versions found on the route
     * @throws IOException          if the request fails or an entry is invalid
     * @throws InterruptedException if the thread is interrupted
     */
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

    /**
     * Downloads (or returns from cache) the OptiFine installer for the
     * given version. Installers are verified against BMCLAPI checksum
     * headers and checked for the installer class before being trusted.
     *
     * @param version the OptiFine version
     * @return the installer jar path
     * @throws IOException          if the download or verification fails
     * @throws InterruptedException if the thread is interrupted
     */
    Path installer(OptiFineVersion version) throws IOException, InterruptedException {
        String route = LoaderCatalog.segment(version.minecraftVersion()) + "/"
                + LoaderCatalog.segment(version.type()) + "/" + LoaderCatalog.segment(version.patch());
        Path directory = ArtifactStore.resolve(cache.resolve("installers/optifine"), route);
        Path jar = directory.resolve("installer.jar");
        Path hashFile = directory.resolve("installer.sha256");

        if (Files.isRegularFile(jar) && Files.isRegularFile(hashFile) && Files.size(hashFile) == 64) {
            String cachedHash = Files.readString(hashFile, StandardCharsets.US_ASCII);
            if (cachedHash.equals(ArtifactStore.hash(jar, "SHA-256"))) {
                return jar;
            }
        }

        var download = ArtifactStore.artifact(jar, api.resolve(route).toString(), null, null);
        store.fetch(download, OptiFineCatalog::verifyInstaller);
        ArtifactStore.writeText(hashFile, ArtifactStore.hash(jar, "SHA-256"));
        return jar;
    }

    /**
     * A BMCLAPI OptiFine catalog entry.
     *
     * @param mcversion the Minecraft version
     * @param type      the OptiFine build type
     * @param patch     the OptiFine patch version
     * @param filename  the installer file name
     * @param forge     whether this is a Forge build
     */
    private record Entry(String mcversion, String type, String patch, String filename, String forge) {
    }
}
