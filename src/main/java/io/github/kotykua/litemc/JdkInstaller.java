package io.github.kotykua.litemc;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Downloads and installs an Eclipse Temurin JDK into the shared cache directory. */
final class JdkInstaller {
    private static final String JDK_ROOT = "jdks";

    private final Path cacheDirectory;
    private final ArtifactStore store;
    private final ProcessRunner processRunner;

    /** Creates an installer that runs {@code tar} as an external process. */
    JdkInstaller(Path cacheDirectory, ArtifactStore store) {
        this(cacheDirectory, store, command -> new ProcessBuilder(command).start());
    }

    /** Creates an installer; {@code processRunner} lets tests control external process execution. */
    JdkInstaller(Path cacheDirectory, ArtifactStore store, ProcessRunner processRunner) {
        this.cacheDirectory = Objects.requireNonNull(cacheDirectory, "cacheDirectory").toAbsolutePath().normalize();
        this.store = Objects.requireNonNull(store, "store");
        this.processRunner = Objects.requireNonNull(processRunner, "processRunner");
    }

    @FunctionalInterface
    interface ProcessRunner {
        Process start(List<String> command) throws IOException;
    }

    /** Downloads and installs the given Temurin asset. Returns the JDK home directory. */
    Path install(JdkCatalog.JdkAsset asset) throws IOException, InterruptedException {
        Objects.requireNonNull(asset, "asset");
        // Path-traversal guard: version and filename come from an untrusted server response,
        // so they are validated exactly like every other file name in the project.
        Path versionDir = ArtifactStore.resolve(cacheDirectory.resolve(JDK_ROOT), "temurin-" + asset.version());
        Path jdkHome = versionDir;
        Path marker = jdkHome.resolve(".installed");
        if (Files.isRegularFile(marker)) {
            return jdkHome;
        }

        Path archiveDir = cacheDirectory.resolve("installers");
        Path archive = ArtifactStore.resolve(archiveDir,
                "temurin-" + asset.version() + "-" + asset.filename());
        ArtifactStore.Download download = ArtifactStore.artifact(archive, asset.downloadUrl(), asset.sha256(), null);
        store.ensureMaven(download);

        try {
            extract(archive, jdkHome);
        } catch (Exception extractionFailure) {
            // Remove any half-extracted tree so the next attempt starts clean.
            try {
                Files.walkFileTree(jdkHome, new SimpleFileVisitor<Path>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                        Files.delete(file);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                        if (exc != null) throw exc;
                        Files.delete(dir);
                        return FileVisitResult.CONTINUE;
                    }
                });
            } catch (IOException cleanupFailure) {
                extractionFailure.addSuppressed(cleanupFailure);
            }
            throw extractionFailure;
        }
        Files.createDirectories(jdkHome.getParent());
        Files.writeString(marker, "");
        return jdkHome;
    }

    private void extract(Path archive, Path target) throws IOException, InterruptedException {
        String name = archive.getFileName().toString();
        if (name.endsWith(".zip")) {
            extractZip(archive, target);
            return;
        }
        if (!tarAvailable()) {
            throw new IOException("The 'tar' utility is required to extract .tar.gz JDK archives but was not found");
        }
        Files.createDirectories(target);
        Process process;
        try {
            process = processRunner.start(List.of("tar", "-xzf", archive.toString(), "-C", target.toString(),
                    "--strip-components=1"));
        } catch (IOException ioFailure) {
            throw new IOException("The 'tar' utility is required to extract .tar.gz JDK archives but was not found",
                    ioFailure);
        }
        int code = process.waitFor();
        if (code != 0) {
            throw new IOException("Failed to extract JDK archive " + archive + " (exit code " + code + ")");
        }
    }

    private boolean tarAvailable() {
        try {
            Process probe = processRunner.start(List.of("tar", "--version"));
            return probe.waitFor(5, TimeUnit.SECONDS) && probe.exitValue() == 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static void extractZip(Path archive, Path target) throws IOException {
        Files.createDirectories(target);
        Path base = target.toRealPath();
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    zip.closeEntry();
                    continue;
                }
                // Backslashes appear in Windows-built zip files; normalize them before splitting.
                String entryName = entry.getName().replace('\\', '/');
                // Strip the top-level archive folder (e.g. "jdk-17.0.5+8/") so the JDK lands directly
                // under the cache directory.
                int slash = entryName.indexOf('/');
                if (slash >= 0) {
                    entryName = entryName.substring(slash + 1);
                }
                if (entryName.isBlank()) {
                    zip.closeEntry();
                    continue;
                }
                // Zip Slip protection: the resolved entry must stay inside the target directory.
                Path resolved = base.resolve(entryName).normalize();
                if (!resolved.startsWith(base)) {
                    throw new IOException("Zip entry escapes target directory: " + entry.getName());
                }
                Files.createDirectories(resolved.getParent());
                Files.copy(zip, resolved, StandardCopyOption.REPLACE_EXISTING);
                zip.closeEntry();
            }
        }
    }
}
