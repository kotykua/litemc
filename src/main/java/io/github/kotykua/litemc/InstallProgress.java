package io.github.kotykua.litemc;

import java.nio.file.Path;

/**
 * Progress of a single file during an installation or download.
 *
 * @param completed  the 1-based ordinal of the file within the operation
 * @param total      the total number of files the operation processes
 * @param file       the path of the file the progress refers to
 * @param downloaded whether the file was downloaded during the operation
 */
public record InstallProgress(int completed, int total, Path file, boolean downloaded) {
}
