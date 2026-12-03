package io.github.kotykua.litemc;

import java.nio.file.Path;

/** Progress for the client, libraries, logging configuration and asset objects. */
public record InstallProgress(int completed, int total, Path file, boolean downloaded) {
}
