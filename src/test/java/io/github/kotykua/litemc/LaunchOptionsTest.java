package io.github.kotykua.litemc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LaunchOptionsTest {
    @TempDir
    Path temp;

    @Test
    void launchOptionsNormalizePathsCopyArgumentsAndSupportDefaults() {
        Path java = temp.resolve("bin/../bin/java");
        var options = new LaunchOptions(java, 2048, new LaunchOptions.Resolution(1280, 720),
                new ArrayList<>(List.of("-Dfixture=true")));

        assertEquals(java.toAbsolutePath().normalize(), options.javaExecutable());
        assertEquals(2048, options.maxMemoryMiB());
        assertEquals(new LaunchOptions.Resolution(1280, 720), options.resolution());
        assertEquals(List.of("-Dfixture=true"), options.extraJvmArguments());
        assertEquals(List.of(), new LaunchOptions(java, 512).extraJvmArguments());
        assertNull(new LaunchOptions(java, 512).resolution());
        assertThrows(UnsupportedOperationException.class,
                () -> options.extraJvmArguments().add("-Dmutated=true"));
    }

    @Test
    void launchOptionsRejectInvalidValues() {
        Path java = temp.resolve("java");
        assertThrows(NullPointerException.class, () -> new LaunchOptions(null, 512));
        assertThrows(IllegalArgumentException.class, () -> new LaunchOptions(java, 0));
        assertThrows(IllegalArgumentException.class, () -> new LaunchOptions(java, -1));
        assertThrows(NullPointerException.class, () -> new LaunchOptions(java, 512, null, null));
        assertThrows(IllegalArgumentException.class, () -> new LaunchOptions.Resolution(0, 720));
        assertThrows(IllegalArgumentException.class, () -> new LaunchOptions.Resolution(1280, -1));
    }
}
