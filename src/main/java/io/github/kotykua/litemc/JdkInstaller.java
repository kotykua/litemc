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

import org.jetbrains.annotations.NotNull;

/**
 * Downloads and extracts Eclipse Temurin JDK archives into the cache directory.
 */
final class JdkInstaller {
    /**
     * The directory (inside the cache) where JDKs are installed.
     */
    private static final String JDK_ROOT = "jdks";

    /**
     * the cache directory holding JDK archives.
     */
    private final Path cacheDirectory;
    /**
     * the artifact store used for downloads.
     */
    private final ArtifactStore store;
    /**
     * starts external processes.
     */
    private final ProcessRunner processRunner;

    /**
     * Creates an installer that starts external processes directly.
     *
     * @param cacheDirectory the cache directory
     * @param store          the artifact store used for downloads
     */
    JdkInstaller(Path cacheDirectory, ArtifactStore store) {
        this(cacheDirectory, store, command -> new ProcessBuilder(command).start());
    }

    /**
     * Creates an installer that starts external processes through the given runner.
     *
     * @param cacheDirectory the cache directory
     * @param store          the artifact store used for downloads
     * @param processRunner  the process runner (injectable for tests)
     */
    JdkInstaller(Path cacheDirectory, ArtifactStore store, ProcessRunner processRunner) {
        this.cacheDirectory = Objects.requireNonNull(cacheDirectory, "cacheDirectory").toAbsolutePath().normalize();
        this.store = Objects.requireNonNull(store, "store");
        this.processRunner = Objects.requireNonNull(processRunner, "processRunner");
    }

    /**
     * Extracts a JDK ZIP archive, dropping the top-level directory of each entry
     * so that the JDK contents end up directly in the target directory.
     *
     * @param archive the ZIP archive
     * @param target  the JDK home directory
     * @throws IOException if an entry escapes the target directory or extraction fails
     */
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
                String entryName = entry.getName().replace('\\', '/');
                int slash = entryName.indexOf('/');
                if (slash >= 0) {
                    entryName = entryName.substring(slash + 1);
                }
                if (entryName.isBlank()) {
                    zip.closeEntry();
                    continue;
                }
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

    /**
     * Installs the given JDK asset and returns the JDK home directory.
     * Nothing is downloaded when a marker file shows the JDK is already installed.
     * A partially extracted installation is removed before the failure is reported.
     *
     * @param asset the JDK asset to install
     * @return the JDK home directory
     * @throws IOException if the download or extraction fails
     */
    Path install(JdkCatalog.JdkAsset asset) throws IOException, InterruptedException {
        Objects.requireNonNull(asset, "asset");
        Path jdkHome = ArtifactStore.resolve(cacheDirectory.resolve(JDK_ROOT), "temurin-" + asset.version());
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
            if (extractionFailure instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            try {
                Files.walkFileTree(jdkHome, new SimpleFileVisitor<>() {
                    @Override
                    @NotNull
                    public FileVisitResult visitFile(@NotNull Path file, @NotNull BasicFileAttributes attrs) throws IOException {
                        Files.delete(file);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    @NotNull
                    public FileVisitResult postVisitDirectory(@NotNull Path dir, @NotNull IOException exc) throws IOException {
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

    /**
     * Extracts a JDK archive: ZIP archives in Java, {@code .tar.gz} archives
     * through the external {@code tar} utility.
     *
     * @param archive the archive to extract
     * @param target  the JDK home directory
     * @throws IOException if extraction fails or {@code tar} is unavailable
     */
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

    /**
     * Checks whether the external {@code tar} utility is available.
     *
     * @return true if tar runs successfully
     */
    private boolean tarAvailable() {
        try {
            Process probe = processRunner.start(List.of("tar", "--version"));
            return probe.waitFor(5, TimeUnit.SECONDS) && probe.exitValue() == 0;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * Starts an external process.
     */
    @FunctionalInterface
    interface ProcessRunner {
        /**
         * Starts an external process.
         *
         * @param command the command and its arguments
         * @return the started process
         * @throws IOException if the process cannot be started
         */
        Process start(List<String> command) throws IOException;
    }
}
