package io.github.kotykua.litemc;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MavenArtifactTest {

    @Test
    void mavenCoordinatesParseAndDerivePathsAndKeys() throws Exception {
        MavenArtifact basic = MavenArtifact.parse("org.example:thing:1.2");
        assertEquals("org/example/thing/1.2/thing-1.2.jar", basic.path());
        assertEquals("org.example:thing:@jar", basic.key());
        MavenArtifact classified = MavenArtifact.parse("org.example:thing:1.2:natives-linux@zip");
        assertEquals("org/example/thing/1.2/thing-1.2-natives-linux.zip", classified.path());
        assertEquals("org.example:thing:natives-linux@zip", classified.key());
        assertEquals("c", MavenArtifact.parse("g:a:v:c").classifier());
    }

    @Test
    void mavenCoordinatesRejectInvalidBoundaries() {
        for (String coordinate : List.of("", "g:a", "g:a:v:c:d", "g::v", ":a:v", "g:a:", "g:a:v:", "g:a:v@", "g:a:v@jar@zip", "g:a:v/evil", "g:a:..", "g:a:v@..")) {
            assertThrows(IOException.class, () -> MavenArtifact.parse(coordinate), coordinate);
        }
        assertThrows(IOException.class, () -> MavenArtifact.parse(null));
    }
}
