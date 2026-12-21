package io.github.kotykua.litemc;

import com.google.gson.JsonObject;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static io.github.kotykua.litemc.Metadata.required;

final class ThirdPartyInstaller {
    static final ReentrantLock LOCAL_INSTALL_LOCK = new ReentrantLock();

    /**
     * Timeout for installer processes; package-private so tests can shorten it instead of waiting
     * minutes for an installer that never finishes.
     */
    static volatile long INSTALLER_TIMEOUT_MILLIS = TimeUnit.MINUTES.toMillis(10);

    private final ArtifactStore store;
    private final Installer installer;

    ThirdPartyInstaller(ArtifactStore store, Installer installer) {
        this.store = store;
        this.installer = installer;
    }

    Metadata.Client forge(Path root, Path jar, Metadata.Client vanilla, boolean repair)
            throws IOException, InterruptedException {
        LOCAL_INSTALL_LOCK.lockInterruptibly();
        try {
            Files.createDirectories(root);
            try (var lockFile = FileChannel.open(root.resolve(".install.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var ignored = lockFile.lock();
                 var archive = new ZipFile(jar.toFile())) {
                var install = Metadata.parse(readEntry(archive, "install_profile.json"), JsonObject.class, "install profile");
                if (install.has("install") && install.has("versionInfo")) {
                    return oldForge(root, archive, install.getAsJsonObject("install"),
                            install.getAsJsonObject("versionInfo"), vanilla);
                }
                verifyGame(vanilla, string(install, "minecraft"));
                String version = LoaderCatalog.segment(string(install, "version"));
                Path installed = profilePath(root, version);
                Path complete = root.resolve(".installed");
                if (repair || !Files.isRegularFile(complete) || !Files.isRegularFile(installed)) {
                    Files.deleteIfExists(complete);
                    seed(root, vanilla);
                    run(root, List.of(java().toString(), "-Djava.awt.headless=true", "-jar", jar.toString(),
                            "--installClient", root.toString()));
                    Metadata.Client profile = Metadata.read(installed, Metadata.Client.class);
                    verifyGame(vanilla, profile.inheritsFrom());
                    ArtifactStore.writeText(complete, version);
                    return profile;
                }
                return Metadata.read(installed, Metadata.Client.class);
            }
        } finally {
            LOCAL_INSTALL_LOCK.unlock();
        }
    }

    private Metadata.Client oldForge(Path root, ZipFile archive, JsonObject install,
                                    JsonObject version, Metadata.Client vanilla) throws IOException {
        verifyGame(vanilla, string(install, "minecraft"));
        String coordinate = string(install, "path");
        String path = MavenArtifact.parse(coordinate).path();
        Path target = ArtifactStore.resolve(root.resolve("libraries"), path);
        ZipEntry entry = required(archive.getEntry(string(install, "filePath")), "bundled Forge JAR");
        if (!Files.isRegularFile(target) || Files.size(target) != entry.getSize()) {
            Files.createDirectories(target.getParent());
            Path temp = Files.createTempFile(target.getParent(), "forge-", ".part");
            try (var input = archive.getInputStream(entry)) {
                Files.copy(input, temp, StandardCopyOption.REPLACE_EXISTING);
                ArtifactStore.copy(temp, target);
            } finally {
                Files.deleteIfExists(temp);
            }
        }
        var client = Metadata.parse(version.toString(), Metadata.Client.class, "legacy Forge profile");
        // The legacy installer bundles the universal artifact without a repository checksum.
        var libraries = new ArrayList<Metadata.Library>();
        for (Metadata.Library library : required(client.libraries(), "legacy Forge libraries")) {
            if (library.name().equals(coordinate)) {
                var artifact = new Metadata.FileEntry("", path, ArtifactStore.hash(target, "SHA-1"),
                        Files.size(target), null);
                library = new Metadata.Library(library.name(), new Metadata.LibraryDownloads(artifact, null),
                        library.rules(), library.natives(), library.extract(), null, null, null);
            }
            libraries.add(library);
        }
        return new Metadata.Client(client.id(), client.type(), client.mainClass(), client.downloads(), client.assetIndex(),
                libraries, client.logging(), client.javaVersion(), client.arguments(), client.minecraftArguments(),
                client.inheritsFrom());
    }

    Metadata.Client optiFine(Path root, Path jar, Metadata.Client vanilla, boolean repair)
            throws IOException, InterruptedException {
        LOCAL_INSTALL_LOCK.lockInterruptibly();
        try {
            Files.createDirectories(root);
            try (var lockFile = FileChannel.open(root.resolve(".install.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var ignored = lockFile.lock()) {
                Path complete = root.resolve(".installed");
                if (!repair && Files.isRegularFile(complete)) {
                    String variant = LoaderCatalog.segment(Files.readString(complete).strip());
                    Path profile = profilePath(root, variant);
                    if (Files.isRegularFile(profile)) {
                        return Metadata.read(profile, Metadata.Client.class);
                    }
                }

                Files.deleteIfExists(complete);
                seed(root, vanilla);
                run(root, List.of(java().toString(), "-Djava.awt.headless=true", "-cp",
                        optiFineClasspath(jar), OptiFineMain.class.getName(), root.toString()));
                try (var folders = Files.list(root.resolve("versions"))) {
                    var variants = folders.filter(Files::isDirectory)
                            .map(path -> path.getFileName().toString())
                            .filter(name -> name.startsWith(vanilla.id() + "-OptiFine")).toList();
                    if (variants.size() != 1) {
                        throw new IOException("OptiFine did not create a profile for Minecraft " + vanilla.id());
                    }
                    String variant = variants.get(0);
                    Metadata.Client profile = Metadata.read(profilePath(root, variant), Metadata.Client.class);
                    verifyGame(vanilla, profile.inheritsFrom());
                    ArtifactStore.writeText(complete, variant);
                    return profile;
                }
            }
        } finally {
            LOCAL_INSTALL_LOCK.unlock();
        }
    }

    static Path localJar(Path file) throws IOException {
        Path jar = file.toAbsolutePath().normalize();
        if (!Files.isRegularFile(jar) || !jar.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
            throw new IOException("Installer JAR not found: " + jar);
        }
        return jar;
    }

    private void seed(Path root, Metadata.Client vanilla) throws IOException, InterruptedException {
        ArtifactStore.Download client = installer.clientJar(vanilla);
        store.ensure(client);
        String id = vanilla.id();
        Path destination = profilePath(root, id);
        ArtifactStore.mirror(client, destination.resolveSibling(id + ".jar"));
        ArtifactStore.copy(client.target().resolveSibling(id + ".json"), destination);
        Path launcherProfiles = root.resolve("launcher_profiles.json");
        if (!Files.isRegularFile(launcherProfiles)) {
            ArtifactStore.writeText(launcherProfiles, "{\"profiles\":{}}");
        }
    }

    private static Path profilePath(Path root, String version) throws IOException {
        return ArtifactStore.resolve(root.resolve("versions"), version + "/" + version + ".json");
    }

    private static void verifyGame(Metadata.Client vanilla, String expected) throws IOException {
        if (!vanilla.id().equals(expected)) {
            throw new IOException("Installer targets Minecraft " + expected + ", requested " + vanilla.id());
        }
    }

    private static String readEntry(ZipFile zip, String name) throws IOException {
        ZipEntry entry = required(zip.getEntry(name), name);
        try (var input = zip.getInputStream(entry)) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String string(JsonObject object, String name) throws IOException {
        return required(object.get(name), name).getAsString();
    }

    private static Path java() {
        String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        return Path.of(System.getProperty("java.home"), "bin", executable).toAbsolutePath();
    }

    private static String optiFineClasspath(Path jar) throws IOException {
        try {
            Path litemc = Path.of(OptiFineMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return litemc + File.pathSeparator + jar;
        } catch (URISyntaxException | IllegalArgumentException failure) {
            throw new IOException("Could not locate the LiteMC classes for the OptiFine installer", failure);
        }
    }

    static final class OptiFineMain {
        public static void main(String[] arguments) throws ReflectiveOperationException {
            Class.forName("optifine.Installer").getMethod("doInstall", File.class)
                    .invoke(null, new File(arguments[0]));
        }
    }

    private static void run(Path root, List<String> command) throws IOException, InterruptedException {
        Path log = root.resolve("installer.log");
        Process process = new ProcessBuilder(command)
                .directory(root.toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();
        try {
            if (!process.waitFor(INSTALLER_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)) {
                throw new IOException("Installer timed out. Log: " + log);
            }
            if (process.exitValue() != 0) {
                throw new IOException("Installer exited with code " + process.exitValue() + ". Log: " + log);
            }
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        }
    }
}
