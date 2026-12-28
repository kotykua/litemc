package io.github.kotykua.litemc;

/**
 * Information about a Minecraft version.
 *
 * @param id               version identifier, e.g. {@code 1.20.1}
 * @param type             version type, e.g. {@code release}
 * @param javaMajorVersion the minimum Java major version required to run the version
 */
public record VersionInfo(String id, String type, int javaMajorVersion) {
}
