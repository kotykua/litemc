package io.github.kotykua.litemc;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ArtifactStoreTest {
    @TempDir
    Path temp;

    @Test
    void refusesMavenArtifactWhenChecksumSidecarIsMissing() throws Exception {
        byte[] unverifiedArtifact = {1, 2, 3, 4};
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/artifact.jar", exchange -> {
                try (exchange) {
                    exchange.sendResponseHeaders(200, unverifiedArtifact.length);
                    exchange.getResponseBody().write(unverifiedArtifact);
                }
            });
            server.start();

            URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            Path target = temp.resolve("artifact.jar");
            var store = new ArtifactStore(HttpClient.newHttpClient());
            var artifact = ArtifactStore.artifact(target, base.resolve("artifact.jar").toString(), null, null);

            assertThrows(java.io.IOException.class, () -> store.ensureMaven(artifact));
            assertFalse(Files.exists(target));
        } finally {
            server.stop(0);
        }
    }
}
