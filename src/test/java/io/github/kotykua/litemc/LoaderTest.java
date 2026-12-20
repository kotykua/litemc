package io.github.kotykua.litemc;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.junit.jupiter.api.Test;

class LoaderTest {

    @Test
    void containsExactlyTheExpectedValues() {
        assertArrayEquals(
                new Loader[] {Loader.FORGE, Loader.NEOFORGE, Loader.FABRIC, Loader.QUILT, Loader.LITELOADER},
                Loader.values());
    }
}
