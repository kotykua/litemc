package io.github.kotykua.litemc;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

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
