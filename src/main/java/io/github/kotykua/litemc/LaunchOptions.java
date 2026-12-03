package io.github.kotykua.litemc;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/** Options for one client process. The Java executable must match the game version's requirements. */
public record LaunchOptions(Path javaExecutable, int maxMemoryMiB, Resolution resolution,
                            List<String> extraJvmArguments) {

    public LaunchOptions {
        javaExecutable = Objects.requireNonNull(javaExecutable, "javaExecutable").toAbsolutePath().normalize();
        if (maxMemoryMiB <= 0) {
            throw new IllegalArgumentException("Maximum heap size must be positive");
        }
        extraJvmArguments = List.copyOf(extraJvmArguments);
    }

    public LaunchOptions(Path javaExecutable, int maxMemoryMiB) {
        this(javaExecutable, maxMemoryMiB, null, List.of());
    }

    public record Resolution(int width, int height) {
        public Resolution {
            if (width <= 0 || height <= 0) {
                throw new IllegalArgumentException("Width and height must be positive");
            }
        }
    }
}
