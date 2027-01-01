package io.github.kotykua.litemc;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class LoaderTest {

    @Test
    void containsExactlyTheExpectedValues() {
        assertArrayEquals(
                new Loader[]{Loader.FORGE, Loader.NEOFORGE, Loader.FABRIC, Loader.QUILT, Loader.LITELOADER},
                Loader.values());
    }
}
