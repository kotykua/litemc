package io.github.kotykua.litemc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;

class InstallProgressTest {

    @Test
    void exposesItsComponents() {
        Path file = Path.of("versions", "1.20.1.jar");
        InstallProgress progress = new InstallProgress(3, 10, file, false);

        assertEquals(3, progress.completed());
        assertEquals(10, progress.total());
        assertEquals(file, progress.file());
        assertFalse(progress.downloaded());
    }

    @Test
    void exposesDownloadedFlag() {
        InstallProgress downloading = new InstallProgress(1, 1, Path.of("world"), true);

        assertTrue(downloading.downloaded());
    }
}
