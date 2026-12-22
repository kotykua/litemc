package io.github.kotykua.litemc;

import java.nio.file.Path;

public record InstallProgress(int completed, int total, Path file, boolean downloaded) {
}
