package io.github.kotykua.litemc;

import java.util.List;
import java.util.Objects;

public record ModrinthVersion(String id, String versionNumber, String versionType,
                              List<String> gameVersions, List<String> loaders, List<ModrinthFile> files) {
    public ModrinthVersion {
        id = Objects.requireNonNull(id, "version ID");
        versionNumber = Objects.requireNonNull(versionNumber, "version number");
        versionType = Objects.requireNonNull(versionType, "version type");
        gameVersions = Objects.requireNonNull(gameVersions, "game versions");
        loaders = Objects.requireNonNull(loaders, "loaders");
        files = Objects.requireNonNull(files, "files");
    }
}
