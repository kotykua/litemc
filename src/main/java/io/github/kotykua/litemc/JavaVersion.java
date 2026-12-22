package io.github.kotykua.litemc;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Detects the major Java version of a Java installation.
 */
final class JavaVersion {
    /** Timeout for the {@code java -version} probe, in seconds. */
    private static final int VERSION_PROBE_TIMEOUT_SECONDS = 10;

    /**
     * Determines the major Java version of the given executable. First reads the
     * {@code release} file of the installation, then falls back to running
     * {@code java -version}.
     *
     * @param javaExecutable path to a Java executable
     * @return the major Java version (e.g. 17 for Java 17)
     * @throws IOException if the version cannot be determined
     */
    static int majorVersion(Path javaExecutable) throws IOException {
        int releaseFile = tryReleaseFile(javaExecutable);
        if (releaseFile >= 0) {
            return releaseFile;
        }
        return probeRuntime(javaExecutable);
    }

    /**
     * Reads the major version from the {@code release} file of the Java installation.
     *
     * @param javaExecutable path to a Java executable
     * @return the major version, or -1 if the file is missing or contains no version
     * @throws IOException if the file cannot be read
     */
    private static int tryReleaseFile(Path javaExecutable) throws IOException {
        Path parent = javaExecutable.toAbsolutePath().getParent();
        if (parent == null) {
            return -1;
        }
        Path release = parent.getParent().resolve("release");
        if (!Files.isRegularFile(release)) {
            return -1;
        }
        Pattern pattern = Pattern.compile("JAVA_VERSION=\"?(\\d+)(?:\\.\\d+)*\"?");
        for (String line : Files.readAllLines(release)) {
            Matcher matcher = pattern.matcher(line);
            if (matcher.find()) {
                return Integer.parseInt(matcher.group(1));
            }
        }
        return -1;
    }

    /**
     * Runs {@code java -version} and parses the version from its output.
     *
     * @param javaExecutable path to a Java executable
     * @return the major version
     * @throws IOException if the process fails, times out, or prints no parsable version
     */
    private static int probeRuntime(Path javaExecutable) throws IOException {
        Process process;
        try {
            process = new ProcessBuilder(javaExecutable.toString(), "-version").redirectErrorStream(true).start();
        } catch (IOException failure) {
            throw new IOException("Could not probe the Java version of " + javaExecutable, failure);
        }
        String output;
        try (var reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            StringBuilder text = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                text.append(line).append('\n');
            }
            output = text.toString();
        } catch (IOException failure) {
            process.destroyForcibly();
            throw new IOException("Could not read java -version output for " + javaExecutable, failure);
        }
        try {
            if (!process.waitFor(VERSION_PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IOException("Timed out probing the Java version of " + javaExecutable);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while probing the Java version of " + javaExecutable, interrupted);
        }
        Matcher matcher = Pattern.compile("(?:version|JAVA_VERSION)[^0-9]*(\\d+)(?:\\.(\\d+))?").matcher(output);
        if (!matcher.find()) {
            throw new IOException("Could not determine the Java version of " + javaExecutable + ": " + output.strip());
        }
        int major = Integer.parseInt(matcher.group(1));
        if (major == 1 && matcher.group(2) != null) {
            major = Integer.parseInt(matcher.group(2));
        }
        return major;
    }
}
