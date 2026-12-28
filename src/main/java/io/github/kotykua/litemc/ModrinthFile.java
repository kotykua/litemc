package io.github.kotykua.litemc;

import java.util.Objects;

/**
 * A downloadable file of a Modrinth version.
 *
 * @param filename file name
 * @param url download URL
 * @param sha1 SHA-1 checksum of the file, or null when not provided
 * @param sha512 SHA-512 checksum of the file, or null when not provided
 * @param size file size in bytes, or null when not provided
 * @param primary whether this file is the primary file of the version
 */
public record ModrinthFile(String filename, String url, String sha1, String sha512,
                           Long size, boolean primary) {
    /**
     * Creates a file, validating the required fields and checksum formats.
     */
    public ModrinthFile {
        filename = Objects.requireNonNull(filename, "file name");
        url = Objects.requireNonNull(url, "file URL");
        if (sha1 != null && !sha1.matches("[0-9a-fA-F]{40}")) {
            throw new IllegalArgumentException("Invalid SHA-1 checksum for " + filename);
        }
        if (sha512 != null && !sha512.matches("[0-9a-fA-F]{128}")) {
            throw new IllegalArgumentException("Invalid SHA-512 checksum for " + filename);
        }
    }
}
