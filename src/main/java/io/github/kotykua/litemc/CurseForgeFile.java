package io.github.kotykua.litemc;

import java.util.List;
import java.util.Objects;

/**
 * A downloadable file of a CurseForge project.
 *
 * @param id           file ID
 * @param modId        the ID of the project the file belongs to
 * @param fileName     file name
 * @param releaseType  release type ({@code release}, {@code beta}, or {@code alpha}), or null
 * @param gameVersions the game versions the file supports
 * @param isAvailable  whether the file is available for download
 * @param isServerPack whether the file is a server pack
 * @param downloadUrl  direct download URL, or null when it must be resolved through the API
 * @param sha1         SHA-1 checksum of the file, or null when not provided
 * @param md5          MD5 checksum of the file, or null when SHA-1 is not provided
 * @param size         file size in bytes, or null when not provided
 */
public record CurseForgeFile(long id, long modId, String fileName, String releaseType,
                             List<String> gameVersions, boolean isAvailable, boolean isServerPack,
                             String downloadUrl, String sha1, String md5, Long size) {
    /**
     * Creates a file, validating the required fields and checksum formats.
     */
    public CurseForgeFile {
        Objects.requireNonNull(fileName, "file name");
        Objects.requireNonNull(gameVersions, "game versions");
        if (sha1 != null && !sha1.matches("[0-9a-fA-F]{40}")) {
            throw new IllegalArgumentException("Invalid SHA-1 checksum for " + fileName);
        }
        if (md5 != null && !md5.matches("[0-9a-fA-F]{32}")) {
            throw new IllegalArgumentException("Invalid MD5 checksum for " + fileName);
        }
    }
}
