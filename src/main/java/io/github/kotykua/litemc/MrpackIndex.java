package io.github.kotykua.litemc;

import java.util.List;
import java.util.Map;

/**
 * The metadata index of a Modrinth modpack (.mrpack).
 *
 * @param formatVersion the format version of the index
 * @param game          the game the pack targets
 * @param versionId     the unique ID of the pack version
 * @param name          the pack name
 * @param summary       the optional short description
 * @param files         the files to download
 * @param dependencies  the pack dependencies, keyed by loader or game ID
 */
public record MrpackIndex(int formatVersion, String game, String versionId, String name, String summary,
                          List<MrpackFile> files, Map<String, String> dependencies) {
}
