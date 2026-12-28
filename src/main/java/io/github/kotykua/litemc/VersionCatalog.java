package io.github.kotykua.litemc;

import java.util.List;
import java.util.Objects;

/**
 * Catalog of Minecraft versions: the latest release and snapshot IDs and
 * the list of all known version IDs.
 *
 * @param latestRelease  ID of the latest release version
 * @param latestSnapshot ID of the latest snapshot version
 * @param versions       all known version entries
 */
public record VersionCatalog(String latestRelease, String latestSnapshot, List<Version> versions) {

    /**
     * Creates a catalog, validating the required fields.
     */
    public VersionCatalog {
        Objects.requireNonNull(latestRelease, "latestRelease");
        Objects.requireNonNull(latestSnapshot, "latestSnapshot");
        versions = List.copyOf(versions);
    }

    /**
     * Finds the version with the given ID.
     *
     * @param id version identifier
     * @return the version entry
     * @throws IllegalArgumentException if no version with the given ID exists
     */
    public Version require(String id) {
        return versions.stream()
                .filter(version -> version.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown Minecraft version: " + id));
    }

    /**
     * A Minecraft version.
     *
     * @param id   version identifier
     * @param type version type (e.g. {@code release}, {@code snapshot})
     */
    public record Version(String id, String type) {
        /**
         * Creates a version, validating the required fields.
         */
        public Version {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(type, "type");
        }
    }
}
