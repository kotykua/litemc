package io.github.kotykua.litemc;

import com.google.gson.Gson;
import com.google.gson.annotations.SerializedName;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Objects;

/** Resolves Eclipse Temurin JDK download assets from the Adoptium API. */
final class JdkCatalog {
    static final String ADOPTIUM_LATEST = "https://api.adoptium.net/v3/assets/latest/";
    private static final Gson GSON = new Gson();

    private final ArtifactStore store;
    private final URI adoptiumApi;

    JdkCatalog(ArtifactStore store) {
        this(store, URI.create(ADOPTIUM_LATEST));
    }

    JdkCatalog(ArtifactStore store, URI adoptiumApi) {
        this.store = Objects.requireNonNull(store, "store");
        this.adoptiumApi = Objects.requireNonNull(adoptiumApi, "adoptiumApi");
    }

    /** Returns the Temurin JDK artifact matching the platform, for the given major version (e.g. 17). */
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

    static String extractSha256(String checksum) {
        if (checksum == null) {
            return null;
        }
        if (checksum.startsWith("sha256:")) {
            return checksum.substring("sha256:".length());
        }
        return checksum;
    }

    record JdkRelease(@SerializedName("version") String version, @SerializedName("files") List<JdkFile> files) {}

    record JdkFile(@SerializedName("filename") String filename,
                   @SerializedName("download_url") String downloadUrl,
                   @SerializedName("checksum") String checksum) {}

    record JdkAsset(String version, String filename, String downloadUrl, String sha256) {}
}
