package io.github.kotykua.litemc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PublicApiContractTest {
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

    @Test
    void versionInfoExposesRuntimeRequirementsAsValue() {
        var info = new VersionInfo("1.20.1", "release", 17);
        assertEquals("1.20.1", info.id());
        assertEquals("release", info.type());
        assertEquals(17, info.javaMajorVersion());
        assertEquals(info, new VersionInfo("1.20.1", "release", 17));
    }

    @Test
    void launcherRejectsInvalidPublicApiArgumentsBeforeNetworkAccess() {
        var launcher = new MinecraftLauncher(temp.resolve("cache"));
        assertThrows(NullPointerException.class, () -> launcher.versionInfo(null));
        assertThrows(NullPointerException.class, () -> launcher.install(null, temp.resolve("game")));
        assertThrows(NullPointerException.class, () -> launcher.install("1.20.1", null));
        assertThrows(NullPointerException.class, () -> launcher.install("1.20.1", temp.resolve("game"), null));
        assertThrows(NullPointerException.class, () -> launcher.loaderVersions(null, "1.20.1"));
        assertThrows(IllegalArgumentException.class, () -> launcher.loaderVersions(Loader.FABRIC, "../bad"));
        assertThrows(NullPointerException.class,
                () -> launcher.install(null, "1.20.1", "1.0", temp.resolve("game")));
        assertThrows(NullPointerException.class,
                () -> launcher.install(Loader.FABRIC, "1.20.1", "1.0", temp.resolve("game"), null));
        assertThrows(NullPointerException.class,
                () -> launcher.installOptiFine((OptiFineVersion) null, temp.resolve("game")));
        assertThrows(NullPointerException.class,
                () -> launcher.installOptiFine(new OptiFineVersion("1.20.1", "HD_U", "I6", null, null),
                        temp.resolve("game"), null));
        assertThrows(NullPointerException.class,
                () -> launcher.installOptiFine("1.20.1", null, temp.resolve("game")));
        assertThrows(java.io.IOException.class,
                () -> launcher.installOptiFine("1.20.1", temp.resolve("missing.jar"), temp.resolve("game")));
        assertThrows(IllegalArgumentException.class,
                () -> launcher.installOptiFine("../bad", temp.resolve("installer.jar"), temp.resolve("game"), p -> {}));
    }
}
