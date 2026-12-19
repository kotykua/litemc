package io.github.kotykua.litemc;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PackagePrivateMetadataPlatformTest {
    @TempDir Path tempDir;

    @Test void metadataReadsAndParsesRecordsAndGenericDtos() throws Exception {
        Path file = tempDir.resolve("manifest.json");
        Files.writeString(file, "{\"latest\":{\"release\":\"1.20\",\"snapshot\":\"snap\"},\"versions\":[{\"id\":\"1.20\",\"type\":\"release\",\"url\":\"u\",\"sha1\":\"h\"}]}");
        Metadata.Manifest manifest = Metadata.read(file, Metadata.Manifest.class);
        assertEquals("1.20", manifest.latest().release());
        assertEquals("snap", manifest.latest().snapshot());
        assertEquals(new Metadata.Entry("1.20", "release", "u", "h"), manifest.versions().get(0));

        Metadata.Client client = Metadata.parse("{\"id\":\"client\",\"javaVersion\":{\"majorVersion\":21},\"arguments\":{\"jvm\":[\"-Xmx1G\"],\"game\":[\"--demo\"]},\"assets\":{\"objects\":{},\"virtual\":true,\"map_to_resources\":false}}", Metadata.Client.class, "client fixture");
        assertEquals("client", client.id());
        assertEquals(21, client.javaVersion().majorVersion());
        assertEquals("-Xmx1G", client.arguments().jvm().get(0).getAsString());
        Metadata.Assets assets = Metadata.parse("{\"objects\":{\"x\":{\"hash\":\"abc\",\"size\":3}},\"virtual\":true,\"map_to_resources\":false}", Metadata.Assets.class, "assets");
        assertTrue(assets.virtual());
        assertEquals(3L, assets.objects().get("x").size());
    }

    @Test void metadataReportsMissingMalformedAndNullValues() throws Exception {
        IOException missing = assertThrows(IOException.class, () -> Metadata.read(tempDir.resolve("absent"), Metadata.Manifest.class));
        assertTrue(missing.getMessage().contains("absent"));
        IOException malformed = assertThrows(IOException.class, () -> Metadata.parse("{", Metadata.Manifest.class, "manifest URL"));
        assertTrue(malformed.getMessage().contains("manifest URL"));
        IOException nullJson = assertThrows(IOException.class, () -> Metadata.parse("null", Metadata.Manifest.class, "null fixture"));
        assertTrue(nullJson.getMessage().contains("null fixture"));
        assertEquals("ok", Metadata.required("ok", "field"));
        assertTrue(assertThrows(IOException.class, () -> Metadata.required(null, "downloads")).getMessage().contains("downloads"));
        Metadata.RuleArgument arg = Metadata.ruleArgument(JsonParser.parseString("{\"rules\":[{\"action\":\"allow\",\"features\":{\"demo\":true}}],\"value\":[\"a\",\"b\"]}"));
        assertEquals("allow", arg.rules().get(0).action());
        assertTrue(arg.value().isJsonArray());
        assertNull(Metadata.ruleArgument(JsonParser.parseString("null")));
    }

    @Test void mavenCoordinatesParseAndDerivePathsAndKeys() throws Exception {
        MavenArtifact basic = MavenArtifact.parse("org.example:thing:1.2");
        assertEquals("org/example/thing/1.2/thing-1.2.jar", basic.path());
        assertEquals("org.example:thing:@jar", basic.key());
        MavenArtifact classified = MavenArtifact.parse("org.example:thing:1.2:natives-linux@zip");
        assertEquals("org/example/thing/1.2/thing-1.2-natives-linux.zip", classified.path());
        assertEquals("org.example:thing:natives-linux@zip", classified.key());
        assertEquals("c", MavenArtifact.parse("g:a:v:c").classifier());
    }

    @Test void mavenCoordinatesRejectInvalidBoundaries() {
        for (String coordinate : List.of("", "g:a", "g:a:v:c:d", "g::v", ":a:v", "g:a:", "g:a:v:", "g:a:v@", "g:a:v@jar@zip", "g:a:v/evil", "g:a:..", "g:a:v@..")) {
            assertThrows(IOException.class, () -> MavenArtifact.parse(coordinate), coordinate);
        }
        assertThrows(IOException.class, () -> MavenArtifact.parse(null));
    }

    @Test void platformBitsAndOrderedOsRules() throws Exception {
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

    @Test void platformCurrentMapsSupportedSystemsAndRejectsUnknownSystems() {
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

    @Test void platformFeatureRulesDefaultMissingFeaturesToFalse() throws Exception {
        Platform platform = new Platform("osx", "14.0", "aarch64");
        assertTrue(platform.allows(List.of(new Metadata.Rule("allow", null, Map.of("demo", true))), Map.of("demo", true)));
        assertFalse(platform.allows(List.of(new Metadata.Rule("allow", null, Map.of("demo", true))), Map.of()));
        assertTrue(platform.allows(List.of(new Metadata.Rule("allow", null, Map.of("demo", false))), Map.of()));
        assertTrue(platform.allows(List.of(new Metadata.Rule("allow", null, Map.of())), null));
    }

    @Test void loaderMergeCombinesAndOverridesArgsLibrariesAndRules() throws Exception {
        Metadata.Library vanillaSame = library("g:shared:1");
        Metadata.Library vanillaKeep = library("g:keep:1");
        Metadata.Library loaderReplace = library("g:shared:2");
        Metadata.Library loaderDisallowed = new Metadata.Library("g:no:1", null, List.of(new Metadata.Rule("disallow", null, null)), null, null, null, null, null);
        Metadata.Client vanilla = client("mc", null, new Metadata.Arguments(List.of(json("baseJvm")), List.of(json("baseGame"))), null,
                List.of(vanillaSame, vanillaKeep), Map.of("k", new Metadata.Logging("old", null)), "release", "baseMain");
        Metadata.Client loader = client("loader", "mc", new Metadata.Arguments(List.of(json("extraJvm")), List.of(json("extraGame"))), null,
                List.of(loaderReplace, loaderDisallowed), Map.of("k", new Metadata.Logging("new", null)), null, "loaderMain");
        Metadata.Client merged = LoaderProfiles.merge(vanilla, loader, new Platform("linux", "6", "x86_64"));
        assertEquals(List.of("baseJvm", "extraJvm"), strings(merged.arguments().jvm()));
        assertEquals(List.of("baseGame", "extraGame"), strings(merged.arguments().game()));
        assertEquals(List.of("g:shared:2", "g:keep:1"), merged.libraries().stream().map(Metadata.Library::name).toList());
        assertEquals("new", merged.logging().get("k").argument());
        assertEquals("loader", merged.id());
        assertEquals("release", merged.type());
        assertEquals("loaderMain", merged.mainClass());
        assertEquals("mc", merged.inheritsFrom());
    }

    @Test void loaderMergeHandlesLegacyArgsAndMalformedInputs() throws Exception {
        Metadata.Client vanillaLegacy = client("mc", null, null, "  --username Steve   --demo ", List.of(), null, "release", "base");
        Metadata.Client loaderArgs = client("l", "mc", new Metadata.Arguments(null, List.of(json("extra"))), null, List.of(), null, null, "loader");
        Metadata.Client merged = LoaderProfiles.merge(vanillaLegacy, loaderArgs, new Platform("linux", "6", "x86_64"));
        assertEquals(List.of("--username", "Steve", "--demo", "extra"), strings(merged.arguments().game()));
        Metadata.Client loaderLegacy = client("l", "mc", null, "--loader", List.of(), null, null, "loader");
        merged = LoaderProfiles.merge(vanillaLegacy, loaderLegacy, new Platform("linux", "6", "x86_64"));
        assertEquals("--loader", merged.minecraftArguments());
        assertNull(merged.arguments().game());
        assertThrows(IOException.class, () -> LoaderProfiles.merge(vanillaLegacy, client("l", "other", null, null, List.of(), null, null, "loader"), new Platform("linux", "6", "x86_64")));
        assertThrows(IOException.class, () -> LoaderProfiles.merge(vanillaLegacy, client("l", "mc", null, null, null, null, null, "loader"), new Platform("linux", "6", "x86_64")));
        Metadata.Client missingVanillaLibraries = client("mc", null, null, null, null, null, null, "base");
        assertThrows(IOException.class, () -> LoaderProfiles.merge(missingVanillaLibraries, loaderLegacy, new Platform("linux", "6", "x86_64")));
        assertThrows(IOException.class, () -> LoaderProfiles.merge(vanillaLegacy, client("l", "mc", null, null, List.of(library("bad-coordinate")), null, null, "loader"), new Platform("linux", "6", "x86_64")));
        assertThrows(IOException.class, () -> LoaderProfiles.merge(vanillaLegacy, client(null, "mc", null, null, List.of(), null, null, "loader"), new Platform("linux", "6", "x86_64")));
        assertThrows(IOException.class, () -> LoaderProfiles.merge(vanillaLegacy, client("l", "mc", null, null, List.of(), null, null, null), new Platform("linux", "6", "x86_64")));
    }

    @Test void loaderMergePrefersLoaderJavaVersionAndHandlesMissingLoaderArguments() throws Exception {
        Metadata.Client vanillaWithJava = new Metadata.Client("mc", "release", "baseMain", null, null, List.of(), null,
                new Metadata.JavaVersion(17), new Metadata.Arguments(List.of(json("baseJvm")), List.of(json("baseGame"))), null, null);
        Metadata.Client loaderWithJava = new Metadata.Client("l", "release", "loaderMain", null, null, List.of(), null,
                new Metadata.JavaVersion(21), null, null, "mc");
        Metadata.Client merged = LoaderProfiles.merge(vanillaWithJava, loaderWithJava, new Platform("linux", "6", "x86_64"));
        assertEquals(21, merged.javaVersion().majorVersion());
        assertEquals(List.of("baseJvm"), strings(merged.arguments().jvm()));
        assertEquals(List.of("baseGame"), strings(merged.arguments().game()));

        Metadata.Client vanillaWithoutJava = new Metadata.Client("mc", "release", "baseMain", null, null, List.of(), null,
                null, new Metadata.Arguments(List.of(json("baseJvm")), List.of(json("baseGame"))), null, null);
        Metadata.Client loaderWithoutArgs = new Metadata.Client("l", "release", "loaderMain", null, null, List.of(), null,
                null, null, null, "mc");
        Metadata.Client inherited = LoaderProfiles.merge(vanillaWithoutJava, loaderWithoutArgs, new Platform("linux", "6", "x86_64"));
        assertNull(inherited.javaVersion());
        assertEquals(List.of("baseJvm"), strings(inherited.arguments().jvm()));
        assertEquals(List.of("baseGame"), strings(inherited.arguments().game()));
    }

    private static void restoreProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    private static Metadata.Library library(String name) {
        return new Metadata.Library(name, null, null, null, null, null, null, null);
    }
    private static com.google.gson.JsonElement json(String value) { return new com.google.gson.JsonPrimitive(value); }
    private static List<String> strings(List<com.google.gson.JsonElement> values) { return values.stream().map(com.google.gson.JsonElement::getAsString).toList(); }
    private static Metadata.Client client(String id, String inherits, Metadata.Arguments args, String legacy,
                                          List<Metadata.Library> libraries, Map<String, Metadata.Logging> logging,
                                          String type, String mainClass) {
        return new Metadata.Client(id, type, mainClass, null, null, libraries, logging, null, args, legacy, inherits);
    }
}
