package io.github.kotykua.litemc;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LoaderProfilesTest {

    private static Metadata.Library library(String name) {
        return new Metadata.Library(name, null, null, null, null, null, null, null);
    }

    private static com.google.gson.JsonElement json(String value) {
        return new com.google.gson.JsonPrimitive(value);
    }

    private static List<String> strings(List<com.google.gson.JsonElement> values) {
        return values.stream().map(com.google.gson.JsonElement::getAsString).toList();
    }

    private static Metadata.Client client(String id, String inherits, Metadata.Arguments args, String legacy,
                                          List<Metadata.Library> libraries, Map<String, Metadata.Logging> logging,
                                          String type, String mainClass) {
        return new Metadata.Client(id, type, mainClass, null, null, libraries, logging, null, args, legacy, inherits);
    }

    @Test
    void loaderMergeCombinesAndOverridesArgsLibrariesAndRules() throws Exception {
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

    @Test
    void loaderMergeHandlesLegacyArgsAndMalformedInputs() throws Exception {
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

    @Test
    void loaderMergePrefersLoaderJavaVersionAndHandlesMissingLoaderArguments() throws Exception {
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
}
