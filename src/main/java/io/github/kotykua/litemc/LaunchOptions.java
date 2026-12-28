package io.github.kotykua.litemc;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * Options for launching a Minecraft game process.
 *
 * @param javaExecutable    path to the Java executable
 * @param maxMemoryMiB      maximum heap size in MiB
 * @param resolution        optional window resolution
 * @param extraJvmArguments additional JVM arguments
 */
public record LaunchOptions(Path javaExecutable, int maxMemoryMiB, Resolution resolution,
                            List<String> extraJvmArguments) {

    /**
     * Creates launch options, validating the heap size and normalizing the Java executable path.
     */
    public LaunchOptions {
        javaExecutable = Objects.requireNonNull(javaExecutable, "javaExecutable").toAbsolutePath().normalize();
        if (maxMemoryMiB <= 0) {
            throw new IllegalArgumentException("Maximum heap size must be positive");
        }
        extraJvmArguments = List.copyOf(extraJvmArguments);
    }

    /**
     * Launch with the given Java executable and maximum heap size.
     *
     * @param javaExecutable path to the Java executable
     * @param maxMemoryMiB   maximum heap size in MiB
     */
    public LaunchOptions(Path javaExecutable, int maxMemoryMiB) {
        this(javaExecutable, maxMemoryMiB, null, List.of());
    }

    /**
     * Window resolution in pixels.
     *
     * @param width  width in pixels
     * @param height height in pixels
     */
    public record Resolution(int width, int height) {
        /**
         * Creates a resolution, validating the dimensions.
         */
        public Resolution {
            if (width <= 0 || height <= 0) {
                throw new IllegalArgumentException("Width and height must be positive");
            }
        }
    }
}
