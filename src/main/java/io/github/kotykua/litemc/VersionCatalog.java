package io.github.kotykua.litemc;

import java.util.List;
import java.util.Objects;

public record VersionCatalog(String latestRelease, String latestSnapshot, List<Version> versions) {

    public VersionCatalog {
        Objects.requireNonNull(latestRelease, "latestRelease");
        Objects.requireNonNull(latestSnapshot, "latestSnapshot");
        versions = List.copyOf(versions);
    }

    public Version require(String id) {
        return versions.stream()
                .filter(version -> version.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown Minecraft version: " + id));
    }

    public record Version(String id, String type) {
        public Version {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(type, "type");
        }
    }
}
