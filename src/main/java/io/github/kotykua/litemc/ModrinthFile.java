package io.github.kotykua.litemc;

import java.util.Objects;

/** A downloadable file of a Modrinth version. */
public record ModrinthFile(String filename, String url, String sha1, Long size, boolean primary) {
    public ModrinthFile {
        filename = Objects.requireNonNull(filename, "file name");
        url = Objects.requireNonNull(url, "file URL");
        if (sha1 != null && !sha1.matches("[0-9a-fA-F]{40}")) {
            throw new IllegalArgumentException("Invalid SHA-1 checksum for " + filename);
        }
    }
}
