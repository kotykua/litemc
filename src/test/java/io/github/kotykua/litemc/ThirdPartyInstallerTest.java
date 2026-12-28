package io.github.kotykua.litemc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.io.File;
import java.io.FileOutputStream;
import java.util.jar.Attributes;
import java.util.jar.Manifest;
import javax.tools.ToolProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

class ThirdPartyInstallerTest {
    @TempDir
    Path temp;

    @Test
    void localJarAcceptsNormalizedJarPath() throws Exception {
        Path jar = writeJar(temp.resolve("install.jar"), Map.of("payload", "x"));
        assertEquals(jar.toAbsolutePath().normalize(), ThirdPartyInstaller.localJar(jar));
        assertEquals(jar.toAbsolutePath().normalize(), ThirdPartyInstaller.localJar(jar.getParent().resolve(".").resolve("install.jar")));
    }

    @Test
    void localJarRejectsMissingDirectoryAndNonJarFiles() throws Exception {
        Path directory = Files.createDirectory(temp.resolve("directory.jar"));
        Path text = Files.writeString(temp.resolve("installer.zip"), "not a jar");
        assertThrows(IOException.class, () -> ThirdPartyInstaller.localJar(temp.resolve("missing.jar")));
        assertThrows(IOException.class, () -> ThirdPartyInstaller.localJar(directory));
        assertThrows(IOException.class, () -> ThirdPartyInstaller.localJar(text));
    }

    @Test
    void legacyForgeExtractsEmbeddedJarAndAddsItsChecksum() throws Exception {
        Path root = temp.resolve("legacy");
        Path jar = legacyForgeJar("1.20.1", "1.20.1-forge", true);
        Metadata.Client vanilla = vanilla("1.20.1");

        Metadata.Client installed = installer().forge(root, jar, vanilla, false);

        assertEquals("1.20.1", installed.inheritsFrom());
        Metadata.Library library = installed.libraries().get(0);
        assertEquals("net.minecraftforge:forge:1.20.1-47.0.0:universal", library.name());
        assertNotNull(library.downloads().artifact().sha1());
        assertEquals("embedded forge artifact", Files.readString(root.resolve("libraries/net/minecraftforge/forge/1.20.1-47.0.0/forge-1.20.1-47.0.0-universal.jar")));
    }

    @Test
    void legacyForgeReusesExistingBundledArtifactOnRepeatInstall() throws Exception {
        Path root = temp.resolve("legacy-repeat");
        Path jar = legacyForgeJar("1.20.1", "1.20.1-forge", true);
        Metadata.Client vanilla = vanilla("1.20.1");

        Metadata.Client first = installer().forge(root, jar, vanilla, false);
        Path target = root.resolve("libraries/net/minecraftforge/forge/1.20.1-47.0.0/forge-1.20.1-47.0.0-universal.jar");
        String content = Files.readString(target);
        Metadata.Client second = installer().forge(root, jar, vanilla, false);

        assertEquals(first.libraries().get(0).downloads().artifact().sha1(),
                second.libraries().get(0).downloads().artifact().sha1());
        assertEquals(content, Files.readString(target));
    }

    @Test
    void legacyForgeRejectsWrongGameAndMissingRequiredEmbeddedJar() throws Exception {
        Path wrongGame = legacyForgeJar("1.19.4", "1.20.1-forge", true);
        Path missing = legacyForgeJar("1.20.1", "1.20.1-forge", false);
        Metadata.Client vanilla = vanilla("1.20.1");

        assertTrue(assertThrows(IOException.class, () -> installer().forge(temp.resolve("wrong"), wrongGame, vanilla, false))
                .getMessage().contains("targets Minecraft"));
        assertTrue(assertThrows(IOException.class, () -> installer().forge(temp.resolve("missing"), missing, vanilla, false))
                .getMessage().contains("bundled Forge JAR"));
    }

    @Test
    void forgeRejectsCorruptZip() throws Exception {
        Path corrupt = Files.write(temp.resolve("corrupt.jar"), "not a zip".getBytes(StandardCharsets.UTF_8));
        Metadata.Client vanilla = vanilla("1.20.1");
        assertThrows(IOException.class, () -> installer().forge(temp.resolve("corrupt"), corrupt, vanilla, false));
    }

    @Test
    void forgeModernProfileCacheHitReadsExistingProfileWithoutInstallerProcess() throws Exception {
        Path root = temp.resolve("modern");
        Path jar = modernForgeJar();
        Path profile = root.resolve("versions/1.20.1-forge-47.0.0/1.20.1-forge-47.0.0.json");
        Files.createDirectories(profile.getParent());
        Files.writeString(profile, clientJson("1.20.1-forge-47.0.0", "1.20.1"));
        Files.writeString(root.resolve(".installed"), "47.0.0");

        Metadata.Client result = installer().forge(root, jar, vanilla("1.20.1"), false);
        assertEquals("1.20.1", result.inheritsFrom());
        assertEquals("1.20.1-forge-47.0.0", result.id());
    }

    @Test
    void modernForgeInstallerExecutesAndCreatesProfile() throws Exception {
        Path root = temp.resolve("modern-execution");
        Path jar = forgeExecutableJar();
        Metadata.Client result = installer().forge(root, jar, vanilla("1.20.1"), false);
        assertEquals("1.20.1-forge-47.0.0", result.id());
        assertEquals("1.20.1-forge-47.0.0", Files.readString(root.resolve(".installed")));
    }

    @Test
    void optiFineInstallerExecutesAndCreatesProfile() throws Exception {
        Path root = temp.resolve("optifine-execution");
        Path jar = optiFineInstallerJar();
        Metadata.Client result = installer().optiFine(root, jar, vanilla("1.20.1"), false);
        assertEquals("1.20.1-OptiFine_HD_U_I6", result.id());
        assertEquals(result.id(), Files.readString(root.resolve(".installed")));
    }

    @Test
    void optiFineInstallerWithoutProfileOrFailingProcessIsRejected() throws Exception {
        Path noProfile = optiFineJar("package optifine;\npublic final class Installer {\n"
                + "public static void doInstall(java.io.File root) {}\n}\n");
        Metadata.Client vanilla = vanilla("1.20.1");
        IOException missing = assertThrows(IOException.class,
                () -> installer().optiFine(temp.resolve("optifine-none"), noProfile, vanilla, false));
        assertTrue(missing.getMessage().contains("did not create a profile"), missing.getMessage());

        Path failing = optiFineJar("package optifine;\npublic final class Installer {\n"
                + "public static void doInstall(java.io.File root) { System.exit(3); }\n}\n");
        IOException exit = assertThrows(IOException.class,
                () -> installer().optiFine(temp.resolve("optifine-fail"), failing, vanilla, false));
        assertTrue(exit.getMessage().contains("exited with code 3"), exit.getMessage());
    }

    @Test
    void optiFineCacheHitReturnsExistingProfileWithoutInstallerProcess() throws Exception {
        Path root = temp.resolve("optifine");
        Path profile = root.resolve("versions/1.20.1-OptiFine_HD_U_I6/1.20.1-OptiFine_HD_U_I6.json");
        Files.createDirectories(profile.getParent());
        Files.writeString(profile, clientJson("1.20.1-OptiFine_HD_U_I6", "1.20.1"));
        Files.writeString(root.resolve(".installed"), "1.20.1-OptiFine_HD_U_I6\n");

        Metadata.Client result = installer().optiFine(root, Path.of("unused.jar"), vanilla("1.20.1"), false);
        assertEquals("1.20.1-OptiFine_HD_U_I6", result.id());
    }

    @Test
    void optiFineInvalidCacheFallsThroughToInstallerAndFailsOnMissingInstallerJar() throws Exception {
        Path root = temp.resolve("optifine-invalid");
        Files.createDirectories(root);
        Files.writeString(root.resolve(".installed"), "../escape");
        assertThrows(IllegalArgumentException.class, () -> installer().optiFine(root, Path.of("missing-optifine.jar"), vanilla("1.20.1"), false));
        assertTrue(Files.isRegularFile(root.resolve(".installed")));
    }

    @Test
    void optiFineMainReflectivelyRunsPackagedInstallerAndExposesConstructor() throws Exception {
        assertNotNull(new ThirdPartyInstaller.OptiFineMain());
        Path root = temp.resolve("optifine-main-root");
        ThirdPartyInstaller.OptiFineMain.main(new String[]{root.toString()});
        Path profile = root.resolve("versions/1.20.1-OptiFine_HD_U_I6/1.20.1-OptiFine_HD_U_I6.json");
        assertTrue(Files.isRegularFile(profile));
        assertTrue(Files.readString(profile).contains("\"inheritsFrom\":\"1.20.1\""));
    }

    @Test
    void interruptingInstallerProcessWaitDestroysRunningChild() throws Exception {
        Path root = temp.resolve("optifine-interrupt");
        Path jar = optiFineJar("package optifine;\n"
                + "public final class Installer {\n"
                + "public static void doInstall(java.io.File root) throws Exception {\n"
                + "new java.io.File(root, \"started\").createNewFile();\n"
                + "Thread.sleep(60000L);\n"
                + "}\n}\n");
        Path started = root.resolve("started");
        Thread testThread = Thread.currentThread();
        java.util.concurrent.atomic.AtomicBoolean finished = new java.util.concurrent.atomic.AtomicBoolean();
        Thread interrupter = new Thread(() -> {
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(15);
            while (!finished.get() && !Files.exists(started) && System.nanoTime() < deadline) {
                try {
                    Thread.sleep(20L);
                } catch (InterruptedException ignored) {
                    return;
                }
            }
            if (!finished.get()) {
                testThread.interrupt();
            }
        }, "installer-interrupt");
        interrupter.start();
        try {
            assertThrows(InterruptedException.class,
                    () -> installer().optiFine(root, jar, vanilla("1.20.1"), false));
        } finally {
            finished.set(true);
            interrupter.join(5000);
        }
        assertTrue(Files.exists(started), "installer child process should have started before interruption");
        assertFalse(Thread.interrupted(), "interrupt status is consumed by waitFor");
    }

    @Test
    void optiFineClasspathReportsUnlocatableCodeSource() throws Exception {
        class ForeignLocationLoader extends ClassLoader {
            private final java.security.ProtectionDomain domain;

            ForeignLocationLoader(ClassLoader parent) throws Exception {
                super(parent);
                var source = new java.security.CodeSource(new java.net.URL("file://example.com/litemc/"),
                        (java.security.cert.Certificate[]) null);
                domain = new java.security.ProtectionDomain(source, new java.security.Permissions());
            }

            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.equals("io.github.kotykua.litemc.ThirdPartyInstaller")
                        || name.equals("io.github.kotykua.litemc.ThirdPartyInstaller$OptiFineMain")) {
                    synchronized (getClassLoadingLock(name)) {
                        Class<?> loaded = findLoadedClass(name);
                        if (loaded == null) {
                            loaded = findClass(name);
                        }
                        if (resolve) {
                            resolveClass(loaded);
                        }
                        return loaded;
                    }
                }
                return super.loadClass(name, resolve);
            }

            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                String resource = name.replace('.', '/') + ".class";
                try (var input = getParent().getResourceAsStream(resource)) {
                    if (input == null) {
                        throw new ClassNotFoundException(name);
                    }
                    byte[] bytes = input.readAllBytes();
                    return defineClass(name, bytes, 0, bytes.length, domain);
                } catch (IOException failure) {
                    throw new ClassNotFoundException(name, failure);
                }
            }
        }
        ClassLoader loader = new ForeignLocationLoader(ThirdPartyInstaller.class.getClassLoader());
        Class<?> relocated = loader.loadClass("io.github.kotykua.litemc.ThirdPartyInstaller");
        var method = relocated.getDeclaredMethod("optiFineClasspath", Path.class);
        method.setAccessible(true);

        var thrown = assertThrows(java.lang.reflect.InvocationTargetException.class,
                () -> method.invoke(null, Path.of("installer.jar")));

        IOException failure = assertInstanceOf(IOException.class, thrown.getCause());
        assertTrue(failure.getMessage().contains("Could not locate the LiteMC classes"), failure.getMessage());
    }

    @Test
    void installerProcessTimeoutIsReportedAndChildIsKilled() throws Exception {
        long original = ThirdPartyInstaller.INSTALLER_TIMEOUT_MILLIS;
        ThirdPartyInstaller.INSTALLER_TIMEOUT_MILLIS = 100;
        try {
            Metadata.Client vanilla = vanilla("1.20.1");
            Path root = temp.resolve("timeout");
            Path classes = compileFixture("SleepingInstaller.java", "SleepingInstaller.java");
            Path jar = executableJar(temp.resolve("slow-installer.jar"),
                    Map.of("fixtures/SleepingInstaller.class",
                                    Files.readAllBytes(classes.resolve("fixtures/SleepingInstaller.class")),
                            "install_profile.json",
                                    "{\"minecraft\":\"1.20.1\",\"version\":\"1.20.1-forge-47.0.0\"}"
                                            .getBytes(StandardCharsets.UTF_8)),
                    "fixtures.SleepingInstaller");
            IOException thrown = assertThrows(IOException.class,
                    () -> installer().forge(root, jar, vanilla, false));
            assertTrue(thrown.getMessage().contains("Installer timed out"), thrown.getMessage());
        } finally {
            ThirdPartyInstaller.INSTALLER_TIMEOUT_MILLIS = original;
        }
    }

    private ThirdPartyInstaller installer() {
        ArtifactStore store = new ArtifactStore(java.net.http.HttpClient.newHttpClient());
        Installer installer = new Installer(temp.resolve("cache"), store,
                java.net.URI.create("http://127.0.0.1/assets/"), Platform.current());
        return new ThirdPartyInstaller(store, installer);
    }

    private Path legacyForgeJar(String game, String profileId, boolean embedded) throws IOException {
        String install = "{\"install\":{\"minecraft\":\"" + game + "\",\"path\":\"net.minecraftforge:forge:1.20.1-47.0.0:universal\",\"filePath\":\"maven/forge.jar\"},"
                + "\"versionInfo\":" + clientJson(profileId, game) + "}";
        Map<String, String> entries = new java.util.LinkedHashMap<>();
        entries.put("install_profile.json", install);
        if (embedded) entries.put("maven/forge.jar", "embedded forge artifact");
        return zip(temp.resolve("legacy-" + game + "-" + embedded + ".jar"), entries);
    }

    private Path modernForgeJar() throws IOException {
        return zip(temp.resolve("modern.jar"), Map.of("install_profile.json",
                "{\"minecraft\":\"1.20.1\",\"version\":\"1.20.1-forge-47.0.0\"}"));
    }

    private Path forgeExecutableJar() throws Exception {
        Path classes = compileFixture("ForgeInstallerFixture.java", "ForgeInstallerFixture.java");
        return executableJar(temp.resolve("forge-executable.jar"),
                Map.of("fixtures/ForgeInstallerFixture.class",
                                Files.readAllBytes(classes.resolve("fixtures/ForgeInstallerFixture.class")),
                        "install_profile.json",
                                "{\"minecraft\":\"1.20.1\",\"version\":\"1.20.1-forge-47.0.0\"}".getBytes(StandardCharsets.UTF_8)),
                "fixtures.ForgeInstallerFixture");
    }

    private Path optiFineInstallerJar() throws Exception {
        Path classes = compileFixture("Installer.java", "Installer.java");
        return executableJar(temp.resolve("optifine-executable.jar"),
                Map.of("optifine/Installer.class", Files.readAllBytes(classes.resolve("optifine/Installer.class"))), null);
    }

    @Test
    void javaExecutableSelectionHonorsWindowsOsName() throws Exception {
        String original = System.getProperty("os.name");
        try {
            System.setProperty("os.name", "Windows 11");
            var method = ThirdPartyInstaller.class.getDeclaredMethod("java");
            method.setAccessible(true);
            Path executable = (Path) method.invoke(null);
            assertTrue(executable.getFileName().toString().equals("java.exe"), executable.toString());
        } finally {
            System.setProperty("os.name", original);
        }
    }

    private Path optiFineJar(String source) throws Exception {
        Path output = Files.createDirectories(temp.resolve("compiled-" + java.util.UUID.randomUUID()));
        Path staged = output.resolve("Installer.java");
        Files.writeString(staged, source);
        assertNotNull(ToolProvider.getSystemJavaCompiler(), "Tests require a JDK compiler");
        int result = ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", output.toString(), staged.toString());
        assertEquals(0, result, "Fixture source should compile");
        return executableJar(temp.resolve(java.util.UUID.randomUUID() + ".jar"),
                Map.of("optifine/Installer.class", Files.readAllBytes(output.resolve("optifine/Installer.class"))), null);
    }

    private Path compileFixture(String sourceName, String fileName) throws Exception {
        Path source = Path.of(System.getProperty("user.dir"), "src/test/fixtures/installer", sourceName);
        Path output = Files.createDirectories(temp.resolve("compiled-" + sourceName.replace('.', '-')));
        Path staged = Files.copy(source, output.resolve(fileName), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        assertNotNull(ToolProvider.getSystemJavaCompiler(), "Tests require a JDK compiler");
        int result = ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", output.toString(), staged.toString());
        assertEquals(0, result, "Fixture source should compile");
        return output;
    }

    private static Path executableJar(Path path, Map<String, byte[]> entries, String mainClass) throws IOException {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (mainClass != null) manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, mainClass);
        try (var output = new JarOutputStream(Files.newOutputStream(path), manifest)) {
            for (var entry : entries.entrySet()) {
                output.putNextEntry(new JarEntry(entry.getKey()));
                output.write(entry.getValue());
                output.closeEntry();
            }
        }
        return path;
    }

    private Metadata.Client vanilla(String id) throws IOException {
        Path versionDir = temp.resolve("cache/versions").resolve(id);
        Files.createDirectories(versionDir);
        byte[] jar = "client".getBytes(StandardCharsets.UTF_8);
        Files.write(versionDir.resolve(id + ".jar"), jar);
        Files.writeString(versionDir.resolve(id + ".json"), "{\"id\":\"" + id + "\"}");
        return new Metadata.Client(id, "release", "Main",
                Map.of("client", new Metadata.FileEntry("http://127.0.0.1/client.jar", null, sha1(jar), (long) jar.length, null)),
                null, java.util.List.of(), null, null, null, null, null);
    }

    private static String sha1(byte[] bytes) throws IOException {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-1").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String clientJson(String id, String parent) {
        return "{\"id\":\"" + id + "\",\"type\":\"release\",\"mainClass\":\"Main\",\"inheritsFrom\":\"" + parent + "\",\"libraries\":[{\"name\":\"net.minecraftforge:forge:1.20.1-47.0.0:universal\"}]}";
    }

    private static Path zip(Path destination, Map<String, String> entries) throws IOException {
        try (var output = new JarOutputStream(Files.newOutputStream(destination))) {
            for (var entry : entries.entrySet()) {
                if (entry.getValue() == null) continue;
                output.putNextEntry(new JarEntry(entry.getKey()));
                output.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                output.closeEntry();
            }
        }
        return destination;
    }

    private static Path writeJar(Path destination, Map<String, String> entries) throws IOException {
        return zip(destination, entries);
    }
}
