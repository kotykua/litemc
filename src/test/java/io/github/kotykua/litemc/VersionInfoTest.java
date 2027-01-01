package io.github.kotykua.litemc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class VersionInfoTest {
    @TempDir
    Path temp;

    @Test
    void versionInfoExposesRuntimeRequirementsAsValue() {
        var info = new VersionInfo("1.20.1", "release", 17);
        assertEquals("1.20.1", info.id());
        assertEquals("release", info.type());
        assertEquals(17, info.javaMajorVersion());
        assertEquals(info, new VersionInfo("1.20.1", "release", 17));
    }
}
