package io.github.kotykua.litemc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class OptiFineVersionTest {
    @TempDir
    Path temp;

    @Test
    void optifinePreviewDetectionHandlesPatchAndFilenameForms() {
        assertTrue(new OptiFineVersion("1.20.1", "HD_U", "pre1", null, null).isPreview());
        assertTrue(new OptiFineVersion("1.20.1", "HD_U", "BETA2", null, null).isPreview());
        assertTrue(new OptiFineVersion("1.20.1", "HD_U", "I6", "preview_build.jar", null).isPreview());
        assertFalse(new OptiFineVersion("1.20.1", "HD_U", "I6", "OptiFine.jar", "Forge").isPreview());
        assertThrows(NullPointerException.class, () -> new OptiFineVersion(null, "HD_U", "I6", null, null));
        assertThrows(NullPointerException.class, () -> new OptiFineVersion("1.20.1", null, "I6", null, null));
        assertThrows(NullPointerException.class, () -> new OptiFineVersion("1.20.1", "HD_U", null, null, null));
    }
}
