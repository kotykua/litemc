package io.github.kotykua.litemc;

import java.util.List;
import java.util.Objects;

/**
 * A Modrinth version.
 *
 * @param id version ID
 * @param versionNumber version number
 * @param versionType version type, e.g. {@code release} or {@code snapshot}
 * @param gameVersions the game versions this version supports
 * @param loaders the loaders this version is for
 * @param files the downloadable files of the version
 */
public record ModrinthVersion(String id, String versionNumber, String versionType,
                              List<String> gameVersions, List<String> loaders, List<ModrinthFile> files) {
    /**
     * Creates a version, validating the required fields.
     */
    public ModrinthVersion {
        id = Objects.requireNonNull(id, "version ID");
        versionNumber = Objects.requireNonNull(versionNumber, "version number");
        versionType = Objects.requireNonNull(versionType, "version type");
        gameVersions = Objects.requireNonNull(gameVersions, "game versions");
        loaders = Objects.requireNonNull(loaders, "loaders");
        files = Objects.requireNonNull(files, "files");
    }
}
