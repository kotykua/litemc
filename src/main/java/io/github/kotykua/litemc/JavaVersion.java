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
 * Determines the major version of a JDK/JRE executable so the launcher can reject
 * a Java runtime that is too old for the requested Minecraft version.
 */
final class JavaVersion {
    private static final int VERSION_PROBE_TIMEOUT_SECONDS = 10;

    /** Returns the major Java version of the given executable, or throws if it cannot be determined. */
    static int majorVersion(Path javaExecutable) throws IOException {
        int releaseFile = tryReleaseFile(javaExecutable);
        if (releaseFile >= 0) {
            return releaseFile;
        }
        return probeRuntime(javaExecutable);
    }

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
