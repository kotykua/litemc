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

/**
 * Runs third-party installers (Forge, OptiFine) that package their own
 * profile JSONs, then reads back the produced profiles.
 */
final class ThirdPartyInstaller {
    /**
     * Guards against concurrent third-party installations in the same root.
     */
    static final ReentrantLock LOCAL_INSTALL_LOCK = new ReentrantLock();
    /**
     * Timeout for third-party installer processes.
     */
    static volatile long INSTALLER_TIMEOUT_MILLIS = TimeUnit.MINUTES.toMillis(10);

    /**
     * the artifact store used for downloads.
     */
    private final ArtifactStore store;
    /**
     * the client installer used for downloads.
     */
    private final Installer installer;

    /**
     * Creates an installer wrapper.
     *
     * @param store     the artifact store used for client jar downloads
     * @param installer the installer used to seed the vanilla client jar
     */
    ThirdPartyInstaller(ArtifactStore store, Installer installer) {
        this.store = store;
        this.installer = installer;
    }

    /**
     * Checks that a path points to an existing installer jar.
     *
     * @param file the path
     * @return the normalized path to the jar
     * @throws IOException if the path is not a jar file
     */
    static Path localJar(Path file) throws IOException {
        Path jar = file.toAbsolutePath().normalize();
        if (!Files.isRegularFile(jar) || !jar.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
            throw new IOException("Installer JAR not found: " + jar);
        }
        return jar;
    }

    /**
     * Returns the path of a version profile JSON inside an installer root.
     *
     * @param root    the installer root
     * @param version the version ID
     * @return the profile path
     * @throws IOException if the path is invalid
     */
    private static Path profilePath(Path root, String version) throws IOException {
        return ArtifactStore.resolve(root.resolve("versions"), version + "/" + version + ".json");
    }

    /**
     * Verifies that an installer profile targets the expected vanilla version.
     *
     * @param vanilla  the expected vanilla metadata
     * @param expected the version the installer reports itself as targeting
     * @throws IOException if the versions mismatch
     */
    private static void verifyGame(Metadata.Client vanilla, String expected) throws IOException {
        if (!vanilla.id().equals(expected)) {
            throw new IOException("Installer targets Minecraft " + expected + ", requested " + vanilla.id());
        }
    }

    /**
     * Reads a text entry from a zip archive.
     *
     * @param zip the archive
     * @return the entry contents as UTF-8 text
     * @throws IOException if the entry is missing or cannot be read
     */
    private static String readEntry(ZipFile zip) throws IOException {
        String name = "install_profile.json";
        ZipEntry entry = required(zip.getEntry(name), name);
        try (var input = zip.getInputStream(entry)) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * Reads a string field from a JSON object.
     *
     * @param object the object
     * @param name   the field name
     * @return the string value
     * @throws IOException if the field is missing or not a string
     */
    private static String string(JsonObject object, String name) throws IOException {
        return required(object.get(name), name).getAsString();
    }

    /**
     * Returns the java executable next to the running JVM.
     *
     * @return the java executable path
     */
    private static Path java() {
        String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        return Path.of(System.getProperty("java.home"), "bin", executable).toAbsolutePath();
    }

    /**
     * Builds the classpath for running the OptiFine installer class: the
     * LiteMC classes plus the installer jar.
     *
     * @param jar the OptiFine installer jar
     * @return the classpath string
     * @throws IOException if the LiteMC classes cannot be located
     */
    private static String optiFineClasspath(Path jar) throws IOException {
        try {
            Path litemc = Path.of(OptiFineMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return litemc + File.pathSeparator + jar;
        } catch (URISyntaxException | IllegalArgumentException failure) {
            throw new IOException("Could not locate the LiteMC classes for the OptiFine installer", failure);
        }
    }

    /**
     * Runs an installer process in the given root, logging output to
     * installer.log in that root, and waiting up to the installer timeout.
     *
     * @param root    the installer root
     * @param command the command to run
     * @throws IOException          if the process fails, times out, or exits non-zero
     * @throws InterruptedException if the thread is interrupted
     */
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

    /**
     * Runs the Forge installer for the given vanilla version and returns
     * the produced profile. Old-style installers (with a bundled
     * profile JSON) are handled by {@link #oldForge}. The installation
     * directory is reused when it already contains a finished profile,
     * otherwise the client jar is seeded and the installer jar is run.
     *
     * @param root    the installer root
     * @param jar     the Forge installer jar
     * @param vanilla the vanilla metadata being installed
     * @param repair  whether to re-run even if already installed
     * @return the Forge profile metadata
     * @throws IOException          if the installation fails
     * @throws InterruptedException if the thread is interrupted
     */
    Metadata.Client forge(Path root, Path jar, Metadata.Client vanilla, boolean repair)
            throws IOException, InterruptedException {
        LOCAL_INSTALL_LOCK.lockInterruptibly();
        try {
            Files.createDirectories(root);
            try (var lockFile = FileChannel.open(root.resolve(".install.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var ignored = lockFile.lock();
                 var archive = new ZipFile(jar.toFile())) {
                var install = Metadata.parse(readEntry(archive), JsonObject.class, "install profile");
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

    /**
     * Handles old-style Forge installers that bundle their own jar and
     * install profile inside the installer archive.
     *
     * @param root    the installer root
     * @param archive the installer archive
     * @param install the parsed install JSON object
     * @param version the parsed version JSON object
     * @param vanilla the vanilla metadata being installed
     * @return the Forge profile metadata
     * @throws IOException if reading or parsing fails
     */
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

    /**
     * Runs the OptiFine installer class for the given vanilla version and
     * returns the produced profile. The installation directory is reused
     * when it already contains a finished profile, otherwise the client
     * jar is seeded and the OptiFine main class is run with the installer
     * jar on the classpath.
     *
     * @param root    the installer root
     * @param jar     the OptiFine installer jar
     * @param vanilla the vanilla metadata being installed
     * @param repair  whether to re-run even if already installed
     * @return the OptiFine profile metadata
     * @throws IOException          if the installation fails
     * @throws InterruptedException if the thread is interrupted
     */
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

    /**
     * Seeds an installer root with the vanilla client jar and version JSON
     * required before running a third-party installer.
     *
     * @param root    the installer root
     * @param vanilla the vanilla metadata
     * @throws IOException          if the client jar cannot be downloaded or copied
     * @throws InterruptedException if the thread is interrupted
     */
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

    /**
     * Reflectively runs the OptiFine installer main class for a directory.
     */
    static final class OptiFineMain {
        /**
         * Runs the OptiFine installer main class reflectively for the given directory.
         */
        public static void main(String[] arguments) throws ReflectiveOperationException {
            Class.forName("optifine.Installer").getMethod("doInstall", File.class)
                    .invoke(null, new File(arguments[0]));
        }
    }
}
