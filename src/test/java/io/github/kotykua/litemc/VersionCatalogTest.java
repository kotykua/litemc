package io.github.kotykua.litemc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VersionCatalogTest {
    @TempDir
    Path temp;

    @Test
    void versionCatalogResolvesExactIdsAndIsImmutable() {
        var release = new VersionCatalog.Version("1.21.1", "release");
        var versions = new ArrayList<>(List.of(release, new VersionCatalog.Version("24w33a", "snapshot")));
        var catalog = new VersionCatalog("1.21.1", "24w33a", versions);

        versions.clear();
        assertEquals("1.21.1", catalog.require("1.21.1").id());
        assertEquals(2, catalog.versions().size());
        assertThrows(IllegalArgumentException.class, () -> catalog.require("unknown"));
        assertThrows(UnsupportedOperationException.class,
                () -> catalog.versions().add(new VersionCatalog.Version("x", "release")));
    }

    @Test
    void versionCatalogAndVersionRejectNullRequiredValues() {
        assertThrows(NullPointerException.class, () -> new VersionCatalog(null, "snapshot", List.of()));
        assertThrows(NullPointerException.class, () -> new VersionCatalog("release", null, List.of()));
        assertThrows(NullPointerException.class, () -> new VersionCatalog("release", "snapshot", null));
        assertThrows(NullPointerException.class, () -> new VersionCatalog.Version(null, "release"));
        assertThrows(NullPointerException.class, () -> new VersionCatalog.Version("1.0", null));
    }
}
