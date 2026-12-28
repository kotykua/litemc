package io.github.kotykua.litemc;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * A modpack installation: the base client installed from the pack
 * dependencies, together with the pack index it was built from and the
 * paths of the deployed pack files.
 *
 * @param installation the base installation built from the pack dependencies
 * @param index        the modpack index
 * @param files        the paths of the installed pack files
 */
public record ModpackInstallation(Installation installation, MrpackIndex index,
                                  List<Path> files) {
    /**
     * Creates a modpack installation, validating the required fields.
     */
    public ModpackInstallation {
        Objects.requireNonNull(installation, "installation");
        Objects.requireNonNull(index, "index");
        Objects.requireNonNull(files, "files");
        files = List.copyOf(files);
    }
}
