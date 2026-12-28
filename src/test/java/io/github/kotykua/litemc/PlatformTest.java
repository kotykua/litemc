package io.github.kotykua.litemc;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PlatformTest {

    private static void restoreProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    @Test
    void platformBitsAndOrderedOsRules() throws Exception {
        Platform linux = new Platform("linux", "6.8.1", "amd64");
        assertEquals("64", linux.bits());
        assertEquals("32", new Platform("windows", "10", "x86").bits());
        assertTrue(linux.allows(null, Map.of()));
        assertFalse(linux.allows(List.of(), Map.of()));
        var allowLinux = new Metadata.Rule("allow", new Metadata.OperatingSystem("linux", null, null), null);
        var disallow64 = new Metadata.Rule("disallow", new Metadata.OperatingSystem(null, null, ".*64"), null);
        assertTrue(linux.allows(List.of(allowLinux), Map.of()));
        assertFalse(linux.allows(List.of(allowLinux, disallow64), Map.of()));
        assertTrue(linux.allows(List.of(disallow64, allowLinux), Map.of()));
        assertFalse(linux.allows(List.of(new Metadata.Rule("allow", new Metadata.OperatingSystem("windows", null, null), null)), Map.of()));
        assertTrue(linux.allows(List.of(new Metadata.Rule("allow", new Metadata.OperatingSystem(null, "6\\..*", "amd.*"), null)), Map.of()));
        assertFalse(linux.allows(List.of(new Metadata.Rule("allow", new Metadata.OperatingSystem(null, "6", null), null)), Map.of()));
        IOException badRegex = assertThrows(IOException.class, () -> linux.allows(List.of(new Metadata.Rule("allow", new Metadata.OperatingSystem(null, "[", null), null)), Map.of()));
        assertTrue(badRegex.getMessage().contains("Invalid Minecraft platform rule"));
        assertThrows(IOException.class, () -> linux.allows(List.of(new Metadata.Rule("maybe", null, null)), Map.of()));
    }

    @Test
    void platformCurrentMapsSupportedSystemsAndRejectsUnknownSystems() {
        String previousName = System.getProperty("os.name");
        String previousVersion = System.getProperty("os.version");
        String previousArch = System.getProperty("os.arch");
        try {
            System.setProperty("os.version", "fixture-version");
            System.setProperty("os.arch", "fixture-arch");

            System.setProperty("os.name", "Linux Fixture");
            assertEquals(new Platform("linux", "fixture-version", "fixture-arch"), Platform.current());
            System.setProperty("os.name", "Windows 11");
            assertEquals(new Platform("windows", "fixture-version", "fixture-arch"), Platform.current());
            System.setProperty("os.name", "Mac OS X");
            assertEquals(new Platform("osx", "fixture-version", "fixture-arch"), Platform.current());
            System.setProperty("os.name", "Darwin Kernel");
            assertEquals("osx", Platform.current().name());
            System.setProperty("os.name", "Plan9");
            UnsupportedOperationException unsupported = assertThrows(UnsupportedOperationException.class, Platform::current);
            assertTrue(unsupported.getMessage().contains("plan9"));
        } finally {
            restoreProperty("os.name", previousName);
            restoreProperty("os.version", previousVersion);
            restoreProperty("os.arch", previousArch);
        }
    }

    @Test
    void platformFeatureRulesDefaultMissingFeaturesToFalse() throws Exception {
        Platform platform = new Platform("osx", "14.0", "aarch64");
        assertTrue(platform.allows(List.of(new Metadata.Rule("allow", null, Map.of("demo", true))), Map.of("demo", true)));
        assertFalse(platform.allows(List.of(new Metadata.Rule("allow", null, Map.of("demo", true))), Map.of()));
        assertTrue(platform.allows(List.of(new Metadata.Rule("allow", null, Map.of("demo", false))), Map.of()));
        assertTrue(platform.allows(List.of(new Metadata.Rule("allow", null, Map.of())), null));
    }
}
