package io.github.kotykua.litemc;

/** Runtime requirements for a specific vanilla client. */
public record VersionInfo(String id, String type, int javaMajorVersion) {
}
