package io.github.kotykua.litemc;

import java.util.List;

/**
 * A file described by a modpack index.
 *
 * @param path      the destination path relative to the game directory
 * @param hashes    the SHA-1 and SHA-512 checksums of the file
 * @param env       the environment requirements of the file, or null when absent
 * @param downloads the download URLs
 * @param fileSize  the size of the file in bytes
 */
public record MrpackFile(String path, MrpackHashes hashes, MrpackEnv env, List<String> downloads, Long fileSize) {
    /**
     * Creates a file, normalizing the download URL list.
     */
    public MrpackFile {
        downloads = downloads == null ? List.of() : List.copyOf(downloads);
    }
}
