package io.github.kotykua.litemc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JdkCatalogTest {
    @TempDir
    Path temp;

    @Test
    void latestResolvesLinuxX64AssetFromAdoptium() throws Exception {
        StubHttpClient client = new StubHttpClient(request -> {
            URI uri = request.uri();
            assertTrue(uri.toString().startsWith("https://api.adoptium.net/v3/assets/latest/"), uri.toString());
            assertTrue(uri.toString().contains("/hotspot?"), uri.toString());
            assertTrue(uri.toString().contains("os=linux"), uri.toString());
            assertTrue(uri.toString().contains("image_type=jdk"), uri.toString());
            assertTrue(uri.toString().contains("vendor=eclipse"), uri.toString());
            return StubHttpClient.Reply.ok("""
                    [
                      {
                        "version": "21.0.5+11",
                        "files": [
                          {
                            "filename": "OpenJDK21U-jdk_x64_windows_hotspot_21.0.5_11.zip",
                            "download_url": "https://example.com/windows.zip",
                            "checksum": "sha256:aaaa"
                          },
                          {
                            "filename": "OpenJDK21U-jdk_x64_linux_hotspot_21.0.5_11.tar.gz",
                            "download_url": "https://example.com/linux.tar.gz",
                            "checksum": "sha256:bbbb"
                          }
                        ]
                      }
                    ]
                    """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        });

        JdkCatalog.JdkAsset asset = new JdkCatalog(new ArtifactStore(client)).latest(21, new Platform("linux", "6.8", "amd64"));
        assertEquals("21.0.5+11", asset.version());
        assertEquals("OpenJDK21U-jdk_x64_linux_hotspot_21.0.5_11.tar.gz", asset.filename());
        assertEquals("https://example.com/linux.tar.gz", asset.downloadUrl());
        assertEquals("bbbb", asset.sha256());
    }

    @Test
    void latestResolvesMacOsAsset() throws Exception {
        StubHttpClient client = new StubHttpClient(request -> {
            URI uri = request.uri();
            assertTrue(uri.toString().contains("os=mac"), uri.toString());
            return StubHttpClient.Reply.ok("""
                    [
                      {
                        "version": "17.0.13+11",
                        "files": [
                          {
                            "filename": "OpenJDK17U-jdk_aarch64_mac_hotspot_17.0.13_11.tar.gz",
                            "download_url": "https://example.com/mac.tar.gz",
                            "checksum": "sha256:cccc"
                          }
                        ]
                      }
                    ]
                    """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        });

        JdkCatalog.JdkAsset asset = new JdkCatalog(new ArtifactStore(client)).latest(17, new Platform("osx", "14.0", "aarch64"));
        assertEquals("OpenJDK17U-jdk_aarch64_mac_hotspot_17.0.13_11.tar.gz", asset.filename());
        assertEquals("cccc", asset.sha256());
    }

    @Test
    void latestRejectsUnsupportedPlatform() {
        JdkCatalog catalog = new JdkCatalog(new ArtifactStore(new StubHttpClient(request -> StubHttpClient.Reply.ok("[]".getBytes()))));
        IOException thrown = assertThrows(IOException.class,
                () -> catalog.latest(17, new Platform("solaris", "11", "x86_64")));
        assertTrue(thrown.getMessage().contains("not available for platform solaris"));
    }

    @Test
    void latestThrowsWhenNoArchiveMatches() throws Exception {
        StubHttpClient client = new StubHttpClient(request -> StubHttpClient.Reply.ok("""
                [
                  {
                    "version": "21.0.5+11",
                    "files": [
                      {
                        "filename": "OpenJDK21U-jdk_x64_windows_hotspot_21.0.5_11.zip",
                        "download_url": "https://example.com/windows.zip",
                        "checksum": "sha256:dddd"
                      }
                    ]
                  }
                ]
                """.getBytes(java.nio.charset.StandardCharsets.UTF_8)));

        IOException thrown = assertThrows(IOException.class,
                () -> new JdkCatalog(new ArtifactStore(client)).latest(21, new Platform("linux", "6.8", "amd64")));
        assertTrue(thrown.getMessage().contains("No Temurin JDK archive found"), thrown.getMessage());
    }

    @Test
    void extractSha256StripsPrefix() {
        assertEquals("deadbeef", JdkCatalog.extractSha256("sha256:deadbeef"));
        assertEquals("deadbeef", JdkCatalog.extractSha256("deadbeef"));
        assertNull(JdkCatalog.extractSha256(null));
    }

    @Test
    void latestUsesCustomAdoptiumUriForOfflineTesting() throws Exception {
        StubHttpClient client = new StubHttpClient(request -> {
            URI uri = request.uri();
            assertTrue(uri.toString().startsWith("http://127.0.0.1:"), uri.toString());
            assertTrue(uri.toString().contains("/21/hotspot?"), uri.toString());
            return StubHttpClient.Reply.ok("""
                    [
                      {
                        "version": "21.0.5+11",
                        "files": [
                          {
                            "filename": "OpenJDK21U-jdk_x64_linux_hotspot_21.0.5_11.tar.gz",
                            "download_url": "https://example.com/linux.tar.gz",
                            "checksum": "sha256:bbbb"
                          }
                        ]
                      }
                    ]
                    """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        });

        URI stubApi = URI.create("http://127.0.0.1:12345/");
        JdkCatalog.JdkAsset asset = new JdkCatalog(new ArtifactStore(client), stubApi)
                .latest(21, new Platform("linux", "6.8", "amd64"));
        assertEquals("OpenJDK21U-jdk_x64_linux_hotspot_21.0.5_11.tar.gz", asset.filename());
        assertEquals("bbbb", asset.sha256());
    }

    @Test
    void latestFallsBackToRawArchitectureWhenUnknown() throws Exception {
        StubHttpClient client = new StubHttpClient(request -> {
            URI uri = request.uri();
            assertTrue(uri.toString().contains("architecture=riscv64"), uri.toString());
            return StubHttpClient.Reply.ok("""
                    [
                      {
                        "version": "21.0.5+11",
                        "files": [
                          {
                            "filename": "OpenJDK21U-jdk_x64_linux_hotspot_21.0.5_11.tar.gz",
                            "download_url": "https://example.com/linux.tar.gz",
                            "checksum": "sha256:bbbb"
                          }
                        ]
                      }
                    ]
                    """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        });

        IOException thrown = assertThrows(IOException.class,
                () -> new JdkCatalog(new ArtifactStore(client), URI.create("http://127.0.0.1:1/"))
                        .latest(21, new Platform("linux", "6.8", "riscv64")));
        assertTrue(thrown.getMessage().contains("No Temurin JDK archive found"), thrown.getMessage());
    }

    @Test
    void latestMapsX86ToX32AndArm64ToAarch64() throws Exception {
        StubHttpClient client = new StubHttpClient(request -> {
            URI uri = request.uri();
            assertTrue(uri.toString().contains("architecture=x32"), uri.toString());
            return StubHttpClient.Reply.ok("[]".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        });

        IOException x86 = assertThrows(IOException.class,
                () -> new JdkCatalog(new ArtifactStore(client), URI.create("http://127.0.0.1:1/"))
                        .latest(17, new Platform("windows", "10", "x86")));
        assertTrue(x86.getMessage().contains("No Temurin JDK archive found"), x86.getMessage());

        StubHttpClient client2 = new StubHttpClient(request -> {
            URI uri = request.uri();
            assertTrue(uri.toString().contains("architecture=aarch64"), uri.toString());
            return StubHttpClient.Reply.ok("[]".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        });

        IOException arm = assertThrows(IOException.class,
                () -> new JdkCatalog(new ArtifactStore(client2), URI.create("http://127.0.0.1:1/"))
                        .latest(17, new Platform("linux", "6", "aarch64")));
        assertTrue(arm.getMessage().contains("No Temurin JDK archive found"), arm.getMessage());
    }

    @Test
    void latestResolvesWindowsX64Asset() throws Exception {
        StubHttpClient client = new StubHttpClient(request -> {
            URI uri = request.uri();
            assertTrue(uri.toString().contains("os=windows"), uri.toString());
            assertTrue(uri.toString().contains("architecture=x64"), uri.toString());
            return StubHttpClient.Reply.ok("""
                    [
                      {
                        "version": "21.0.5+11",
                        "files": [
                          {
                            "filename": "OpenJDK21U-jdk_x64_windows_hotspot_21.0.5_11.zip",
                            "download_url": "https://example.com/windows.zip",
                            "checksum": "sha256:eeee"
                          }
                        ]
                      }
                    ]
                    """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        });

        JdkCatalog.JdkAsset asset = new JdkCatalog(new ArtifactStore(client)).latest(21, new Platform("windows", "10", "amd64"));
        assertEquals("OpenJDK21U-jdk_x64_windows_hotspot_21.0.5_11.zip", asset.filename());
        assertEquals("eeee", asset.sha256());
    }

    @Test
    void latestResolvesWindowsX86File() throws Exception {
        StubHttpClient client = new StubHttpClient(request -> {
            URI uri = request.uri();
            assertTrue(uri.toString().contains("os=windows"), uri.toString());
            assertTrue(uri.toString().contains("architecture=x32"), uri.toString());
            return StubHttpClient.Reply.ok("""
                    [
                      {
                        "version": "21.0.5+11",
                        "files": [
                          {
                            "filename": "OpenJDK21U-jdk_x32_windows_hotspot_21.0.5_11.zip",
                            "download_url": "https://example.com/windows.zip",
                            "checksum": "sha256:ffff"
                          }
                        ]
                      }
                    ]
                    """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        });

        JdkCatalog.JdkAsset asset = new JdkCatalog(new ArtifactStore(client)).latest(21, new Platform("windows", "10", "x86"));
        assertEquals("OpenJDK21U-jdk_x32_windows_hotspot_21.0.5_11.zip", asset.filename());
    }
}
