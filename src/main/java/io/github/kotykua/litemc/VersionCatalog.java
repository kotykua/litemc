package io.github.kotykua.litemc;

import java.util.List;
import java.util.Objects;

/** A snapshot of Mojang's vanilla version catalog, in the order published by Mojang. */
public record VersionCatalog(String latestRelease, String latestSnapshot, List<Version> versions) {

    public VersionCatalog {
        Objects.requireNonNull(latestRelease, "latestRelease");
        Objects.requireNonNull(latestSnapshot, "latestSnapshot");
        versions = List.copyOf(versions);
    }

    /** Resolves an exact version ID, such as "1.21.1". */
    public Version require(String id) {
        return versions.stream()
                .filter(version -> version.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown Minecraft version: " + id));
    }

    /** A version advertised by Mojang, with types such as release, snapshot, old_beta and old_alpha. */
    public record Version(String id, String type) {
        public Version {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(type, "type");
        }
    }
}
