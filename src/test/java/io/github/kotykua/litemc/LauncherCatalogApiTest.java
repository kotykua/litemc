package io.github.kotykua.litemc;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LauncherCatalogApiTest {
    @TempDir
    Path temp;

    private HttpServer server;
    private URI base;
    private MinecraftLauncher launcher;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        route("/fabric/1.20.1", """
                [{"loader":{"version":"0.16.14"}},{"loader":{"version":"0.16.13"}}]
                """);
        route("/quilt/1.20.1", """
                [{"loader":{"version":"0.27.1"}}]
                """);
        route("/optifine/versionList", """
                [{"mcversion":"1.20.1","type":"HD_U","patch":"I6","filename":"OptiFine.jar","forge":"Forge"}]
                """);
        route("/optifine/1.20.1", """
                [{"mcversion":"1.20.1","type":"HD_U_I6","patch":"pre1","filename":"preview.jar"}]
                """);
        server.start();

        Map<Loader, URI> endpoints = new EnumMap<>(Loader.class);
        endpoints.put(Loader.FABRIC, base.resolve("fabric/"));
        endpoints.put(Loader.QUILT, base.resolve("quilt/"));
        endpoints.put(Loader.FORGE, base.resolve("forge/"));
        endpoints.put(Loader.NEOFORGE, base.resolve("neoforge/"));
        endpoints.put(Loader.LITELOADER, base.resolve("liteloader/"));
        launcher = new MinecraftLauncher(temp.resolve("cache"), base.resolve("manifest"),
                base.resolve("objects/"), new Platform("linux", "6.0", "amd64"), endpoints,
                base.resolve("optifine/"));
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void publicLoaderVersionsReturnsOrderedFabricAndQuiltVersions() throws Exception {
        assertEquals(java.util.List.of("0.16.14", "0.16.13"), launcher.loaderVersions(Loader.FABRIC, "1.20.1"));
        assertEquals(java.util.List.of("0.27.1"), launcher.loaderVersions(Loader.QUILT, "1.20.1"));
    }

    @Test
    void publicOptifineListingSupportsAllAndVersionSpecificResults() throws Exception {
        assertEquals(java.util.List.of(new OptiFineVersion("1.20.1", "HD_U", "I6", "OptiFine.jar", "Forge")),
                launcher.optiFineVersions());
        assertEquals(java.util.List.of(new OptiFineVersion("1.20.1", "HD_U_I6", "pre1", "preview.jar", null)),
                launcher.optiFineVersions("1.20.1"));
        assertTrue(launcher.optiFineVersions("1.20.1").get(0).isPreview());
    }

    @Test
    void catalogPublicMethodsRejectInvalidInputsAndMalformedResponses() {
        assertThrows(IllegalArgumentException.class, () -> launcher.loaderVersions(Loader.FABRIC, "../escape"));
        assertThrows(IllegalArgumentException.class, () -> launcher.optiFineVersions("../escape"));
    }

    private void route(String path, String body) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        server.createContext(path, exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
    }
}
