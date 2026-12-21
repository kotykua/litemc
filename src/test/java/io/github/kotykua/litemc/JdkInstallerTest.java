package io.github.kotykua.litemc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.zip.ZipEntry;

import static org.junit.jupiter.api.Assertions.*;

class JdkInstallerTest {
    @TempDir
    Path temp;

    @Test
    void installDownloadsVerifiesAndExtractsTarGzip() throws Exception {
        // Build a fake Temurin archive: jdk-17.0.5+8/bin/java
        Path work = Files.createDirectories(temp.resolve("work"));
        Path jdkRoot = work.resolve("jdk-17.0.5+8");
        Files.createDirectories(jdkRoot.resolve("bin"));
        Files.writeString(jdkRoot.resolve("bin/java"), "fake java", StandardCharsets.UTF_8);
        Path archivePath = work.resolve("jdk.tar.gz");
        int tarResult = new ProcessBuilder("tar", "-czf", archivePath.toString(),
                "-C", work.toString(), "jdk-17.0.5+8").start().waitFor();
        assertEquals(0, tarResult);
        byte[] archive = Files.readAllBytes(archivePath);
        String sha1 = sha1(archive);

        JdkCatalog.JdkAsset asset = new JdkCatalog.JdkAsset("17.0.5+8", "jdk.tar.gz",
                "https://example.com/jdk.tar.gz", sha1);
        Path target = temp.resolve("cache");
        StubHttpClient client = new StubHttpClient(request ->
                StubHttpClient.Reply.ok(archive));
        ArtifactStore store = new ArtifactStore(client);
        JdkInstaller installer = new JdkInstaller(target, store);
        Path jdkHome = installer.install(asset);
        assertTrue(Files.isRegularFile(jdkHome.resolve("bin/java")), jdkHome.toString());
        assertEquals("fake java", Files.readString(jdkHome.resolve("bin/java")));
        // second install is a no-op (marker present)
        assertEquals(jdkHome, installer.install(asset));
    }

    @Test
    void installRejectsPathTraversalInVersionAndFilename() throws Exception {
        Path target = temp.resolve("cache");
        StubHttpClient client = new StubHttpClient(request -> StubHttpClient.Reply.ok(new byte[0]));
        ArtifactStore store = new ArtifactStore(client);
        JdkInstaller installer = new JdkInstaller(target, store);

        JdkCatalog.JdkAsset evilVersion = new JdkCatalog.JdkAsset("../../evil", "jdk.tar.gz",
                "https://example.com/jdk.tar.gz", "0".repeat(64));
        IOException v = assertThrows(IOException.class,
                () -> installer.install(evilVersion));
        assertTrue(v.getMessage().contains("Invalid Minecraft file path"), v.getMessage());

        JdkCatalog.JdkAsset evilFile = new JdkCatalog.JdkAsset("17.0.5+8", "../../../evil.tar.gz",
                "https://example.com/jdk.tar.gz", "0".repeat(64));
        IOException f = assertThrows(IOException.class,
                () -> installer.install(evilFile));
        assertTrue(f.getMessage().contains("Invalid Minecraft file path"), f.getMessage());
    }

    @Test
    void installExtractsZipArchiveStrippingRootFolder() throws Exception {
        // Build a fake Temurin zip: jdk-17.0.5+8/bin/java
        Path work = Files.createDirectories(temp.resolve("work"));
        Path jdkRoot = work.resolve("jdk-17.0.5+8");
        Files.createDirectories(jdkRoot.resolve("bin"));
        Files.writeString(jdkRoot.resolve("bin/java"), "fake java", StandardCharsets.UTF_8);
        Path archivePath = work.resolve("jdk.zip");
        try (var out = new java.util.zip.ZipOutputStream(Files.newOutputStream(archivePath))) {
            out.putNextEntry(new java.util.zip.ZipEntry("jdk-17.0.5+8/bin/java"));
            out.write(Files.readAllBytes(jdkRoot.resolve("bin/java")));
            out.closeEntry();
        }
        byte[] archive = Files.readAllBytes(archivePath);
        String sha1 = sha1(archive);

        JdkCatalog.JdkAsset asset = new JdkCatalog.JdkAsset("17.0.5+8", "jdk.zip",
                "https://example.com/jdk.zip", sha1);
        Path target = temp.resolve("cache");
        StubHttpClient client = new StubHttpClient(request -> StubHttpClient.Reply.ok(archive));
        ArtifactStore store = new ArtifactStore(client);
        JdkInstaller installer = new JdkInstaller(target, store);
        Path jdkHome = installer.install(asset);
        assertTrue(Files.isRegularFile(jdkHome.resolve("bin/java")), jdkHome.toString());
        assertEquals("fake java", Files.readString(jdkHome.resolve("bin/java")));
    }

    @Test
    void installRemovesPartiallyExtractedTreeWhenZipFailsMidway() throws Exception {
        Path target = temp.resolve("cache");
        var out = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(out)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("jdk-17.0.5+8/bin/java"));
            zip.write("fake java".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("a/../../evil.txt"));
            zip.write("evil".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        byte[] archive = out.toByteArray();
        StubHttpClient client = new StubHttpClient(request -> StubHttpClient.Reply.ok(archive));
        ArtifactStore store = new ArtifactStore(client);
        JdkInstaller installer = new JdkInstaller(target, store);

        JdkCatalog.JdkAsset asset = new JdkCatalog.JdkAsset("17.0.5+8", "jdk.zip",
                "https://example.com/jdk.zip", sha256(archive));
        IOException thrown = assertThrows(IOException.class, () -> installer.install(asset));
        assertTrue(thrown.getMessage().contains("escapes target directory"), thrown.getMessage());
        assertFalse(Files.exists(target.resolve("jdks/temurin-17.0.5+8")),
                "half-extracted tree must be removed");
        assertFalse(Files.exists(target.resolve("jdks/temurin-17.0.5+8/.installed")));
    }

    @Test
    void installExtractsZipWithDirectoryAndBlankEntries() throws Exception {
        Path target = temp.resolve("cache");
        var out = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(out)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("jdk-17.0.5+8/bin/java"));
            zip.write("fake java".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("jdk-17.0.5+8/bin/"));
            zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry(""));
            zip.closeEntry();
        }
        byte[] archive = out.toByteArray();
        StubHttpClient client = new StubHttpClient(request -> StubHttpClient.Reply.ok(archive));
        ArtifactStore store = new ArtifactStore(client);
        JdkInstaller installer = new JdkInstaller(target, store);

        JdkCatalog.JdkAsset asset = new JdkCatalog.JdkAsset("17.0.5+8", "jdk.zip",
                "https://example.com/jdk.zip", sha256(archive));
        Path jdkHome = installer.install(asset);
        assertTrue(Files.isRegularFile(jdkHome.resolve("bin/java")), jdkHome.toString());
        assertEquals("fake java", Files.readString(jdkHome.resolve("bin/java")));
    }

    @Test
    void installRemovesHalfExtractedTreeWhenTarFails() throws Exception {
        Path target = temp.resolve("cache");
        StubHttpClient client = new StubHttpClient(request -> StubHttpClient.Reply.ok("not a gzip tar archive".getBytes(StandardCharsets.UTF_8)));
        ArtifactStore store = new ArtifactStore(client);
        JdkInstaller installer = new JdkInstaller(target, store);

        byte[] garbage = "not a gzip tar archive".getBytes(StandardCharsets.UTF_8);
        JdkCatalog.JdkAsset asset = new JdkCatalog.JdkAsset("17.0.5+8", "jdk.tar.gz",
                "https://example.com/jdk.tar.gz", sha256(garbage));
        IOException thrown = assertThrows(IOException.class, () -> installer.install(asset));
        assertTrue(thrown.getMessage().contains("Failed to extract JDK archive"), thrown.getMessage());
        assertFalse(Files.exists(target.resolve("jdks/temurin-17.0.5+8")),
                "half-extracted tree must be removed");
        assertFalse(Files.exists(target.resolve("jdks/temurin-17.0.5+8/.installed")));
    }

    @Test
    void installRemovesHalfExtractedTreeWhenZipEscapesTarget() throws Exception {
        Path target = temp.resolve("cache");
        var out = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(out)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("a/../../evil.txt"));
            zip.write("evil".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        byte[] archive = out.toByteArray();
        StubHttpClient client = new StubHttpClient(request -> StubHttpClient.Reply.ok(archive));
        ArtifactStore store = new ArtifactStore(client);
        JdkInstaller installer = new JdkInstaller(target, store);

        JdkCatalog.JdkAsset asset = new JdkCatalog.JdkAsset("17.0.5+8", "jdk.zip",
                "https://example.com/jdk.zip", sha256(archive));
        IOException thrown = assertThrows(IOException.class, () -> installer.install(asset));
        assertTrue(thrown.getMessage().contains("escapes target directory"), thrown.getMessage());
        assertFalse(Files.exists(target.resolve("jdks/temurin-17.0.5+8")),
                "half-extracted tree must be removed");
        assertFalse(Files.exists(target.resolve("jdks/temurin-17.0.5+8/.installed")));
    }

    @Test
    void installFailsWhenTarUtilityIsMissing() throws Exception {
        Path target = temp.resolve("cache");
        byte[] archive = "not a tar archive".getBytes(StandardCharsets.UTF_8);
        StubHttpClient client = new StubHttpClient(request -> StubHttpClient.Reply.ok(archive));
        ArtifactStore store = new ArtifactStore(client);
        JdkInstaller installer = new JdkInstaller(target, store, command -> {
            throw new IOException("tar not found");
        });
        JdkCatalog.JdkAsset asset = new JdkCatalog.JdkAsset("17.0.5+8", "jdk.tar.gz",
                "https://example.com/jdk.tar.gz", sha256(archive));
        IOException thrown = assertThrows(IOException.class, () -> installer.install(asset));
        assertTrue(thrown.getMessage().contains("The 'tar' utility is required"), thrown.getMessage());
        assertFalse(Files.exists(target.resolve("jdks/temurin-17.0.5+8")));
    }

    @Test
    void installReportsIoFailureWhenTarCannotStart() throws Exception {
        Path target = temp.resolve("cache");
        byte[] archive = "not a tar archive".getBytes(StandardCharsets.UTF_8);
        StubHttpClient client = new StubHttpClient(request -> StubHttpClient.Reply.ok(archive));
        ArtifactStore store = new ArtifactStore(client);
        JdkInstaller installer = new JdkInstaller(target, store, command -> {
            if (command.contains("--version")) {
                return new ProcessBuilder("true").start();
            }
            throw new IOException("tar broke");
        });
        JdkCatalog.JdkAsset asset = new JdkCatalog.JdkAsset("17.0.5+8", "jdk.tar.gz",
                "https://example.com/jdk.tar.gz", sha256(archive));
        IOException thrown = assertThrows(IOException.class, () -> installer.install(asset));
        assertTrue(thrown.getMessage().contains("The 'tar' utility is required"), thrown.getMessage());
        assertInstanceOf(IOException.class, thrown.getCause());
        assertFalse(Files.exists(target.resolve("jdks/temurin-17.0.5+8")));
    }

    private static String sha256(byte[] bytes) throws Exception {
        return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static String sha1(byte[] bytes) throws Exception {
        return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes));
    }
}
