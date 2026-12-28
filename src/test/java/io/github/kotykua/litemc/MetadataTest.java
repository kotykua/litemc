package io.github.kotykua.litemc;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class MetadataTest {
    @TempDir
    Path tempDir;

    @Test
    void metadataReadsAndParsesRecordsAndGenericDtos() throws Exception {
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

    @Test
    void metadataReportsMissingMalformedAndNullValues() throws Exception {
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
}
