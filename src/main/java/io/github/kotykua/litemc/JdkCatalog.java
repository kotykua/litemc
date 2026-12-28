package io.github.kotykua.litemc;

import com.google.gson.Gson;
import com.google.gson.annotations.SerializedName;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Objects;

/**
 * Looks up Eclipse Temurin JDK builds through the Adoptium API.
 */
final class JdkCatalog {
    /**
     * The Adoptium API endpoint for the latest JDK assets.
     */
    static final String ADOPTIUM_LATEST = "https://api.adoptium.net/v3/assets/latest/";
    /**
     * the shared JSON parser.
     */
    private static final Gson GSON = new Gson();

    /**
     * the artifact store used for HTTP requests.
     */
    private final ArtifactStore store;
    /**
     * the Adoptium API endpoint.
     */
    private final URI adoptiumApi;

    /**
     * Creates a catalog that talks to the public Adoptium API.
     *
     * @param store the artifact store used for HTTP requests
     */
    JdkCatalog(ArtifactStore store) {
        this(store, URI.create(ADOPTIUM_LATEST));
    }

    /**
     * Creates a catalog that talks to a custom Adoptium API endpoint (e.g. a mirror).
     *
     * @param store       the artifact store used for HTTP requests
     * @param adoptiumApi the API endpoint
     */
    JdkCatalog(ArtifactStore store, URI adoptiumApi) {
        this.store = Objects.requireNonNull(store, "store");
        this.adoptiumApi = Objects.requireNonNull(adoptiumApi, "adoptiumApi");
    }

    /**
     * Checks that an archive file name matches the requested OS,
     * architecture, and the HotSpot JVM.
     *
     * @param filename     the archive file name
     * @param os           the Adoptium OS token ({@code linux}, {@code mac}, {@code windows})
     * @param architecture the Adoptium architecture token
     * @return whether the file matches the platform
     */
    private static boolean isPlatformFile(String filename, String os, String architecture) {
        String osToken = switch (os) {
            case "linux" -> "_linux_";
            case "mac" -> "_mac_";
            case "windows" -> "_windows_";
            default -> null;
        };
        String archToken = switch (architecture) {
            case "x64" -> "_x64_";
            case "x32" -> "_x32_";
            case "aarch64" -> "_aarch64_";
            default -> null;
        };
        return osToken != null && archToken != null
                && filename.contains(osToken) && filename.contains(archToken) && filename.contains("_hotspot_");
    }

    /**
     * Strips the {@code sha256:} prefix from an Adoptium checksum.
     *
     * @param checksum the raw checksum string
     * @return the SHA-256 hex digest, or null if the input is null
     */
    static String extractSha256(String checksum) {
        if (checksum == null) {
            return null;
        }
        if (checksum.startsWith("sha256:")) {
            return checksum.substring("sha256:".length());
        }
        return checksum;
    }

    /**
     * Finds the latest Temurin JDK archive for the given Java major version and platform.
     *
     * @param majorVersion the Java major version (e.g. 17)
     * @param platform     the target platform
     * @return the matching JDK asset
     * @throws IOException if no matching archive is found
     */
    JdkAsset latest(int majorVersion, Platform platform) throws IOException, InterruptedException {
        String os = switch (platform.name()) {
            case "linux" -> "linux";
            case "osx" -> "mac";
            case "windows" -> "windows";
            default -> throw new IOException("Temurin is not available for platform " + platform.name());
        };
        String arch = platform.architecture();
        String architecture;
        if (arch.contains("aarch64") || arch.contains("arm64")) {
            architecture = "aarch64";
        } else if (arch.contains("x86_64") || arch.contains("amd64")) {
            architecture = "x64";
        } else if (arch.contains("x86") || arch.contains("i386") || arch.contains("i686")) {
            architecture = "x32";
        } else {
            architecture = arch;
        }
        URI uri = URI.create(adoptiumApi.toString() + majorVersion + "/hotspot?architecture=" + architecture
                + "&os=" + os + "&image_type=jdk&vendor=eclipse&heap_size=normal&release_status=ga");

        String json = store.readText(uri);
        JdkRelease[] releases = GSON.fromJson(json, JdkRelease[].class);
        if (releases == null || releases.length == 0) {
            throw new IOException("No Temurin JDK archive found for major version " + majorVersion + " on " + os);
        }

        for (JdkRelease release : releases) {
            for (JdkFile file : release.files()) {
                String filename = file.filename();
                if ((filename != null && filename.endsWith(".tar.gz"))
                        || (filename != null && filename.endsWith(".zip"))) {
                    if (isPlatformFile(filename, os, architecture)) {
                        return new JdkAsset(release.version(), file.filename(), file.downloadUrl(), extractSha256(file.checksum()));
                    }
                }
            }
        }
        throw new IOException("No Temurin JDK archive found for major version " + majorVersion + " on " + os);
    }

    /**
     * A JDK release from the Adoptium API.
     *
     * @param version the release version
     * @param files   the downloadable files of the release
     */
    record JdkRelease(@SerializedName("version") String version, @SerializedName("files") List<JdkFile> files) {
    }

    /**
     * A downloadable file of a JDK release.
     *
     * @param filename    the archive file name
     * @param downloadUrl the download URL
     * @param checksum    the checksum (e.g. {@code sha256:...})
     */
    record JdkFile(@SerializedName("filename") String filename,
                   @SerializedName("download_url") String downloadUrl,
                   @SerializedName("checksum") String checksum) {
    }

    /**
     * The selected JDK archive.
     *
     * @param version     the release version
     * @param filename    the archive file name
     * @param downloadUrl the download URL
     * @param sha256      the SHA-256 checksum of the archive
     */
    record JdkAsset(String version, String filename, String downloadUrl, String sha256) {
    }
}
