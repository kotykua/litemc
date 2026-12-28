package io.github.kotykua.litemc;

/**
 * The checksums of a modpack file.
 *
 * @param sha1   the SHA-1 checksum
 * @param sha512 the SHA-512 checksum
 */
public record MrpackHashes(String sha1, String sha512) {
}
