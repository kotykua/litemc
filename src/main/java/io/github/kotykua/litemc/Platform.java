package io.github.kotykua.litemc;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * A Minecraft platform: the operating system, its version, and the CPU architecture.
 * Used to evaluate the platform-specific rules found in Minecraft version metadata.
 *
 * @param name         OS name in the Minecraft format: {@code windows}, {@code osx}, or {@code linux}
 * @param version      OS version string
 * @param architecture CPU architecture string (e.g. {@code amd64}, {@code aarch64})
 */
record Platform(String name, String version, String architecture) {

    /**
     * Detects the current platform.
     *
     * @return the current platform
     * @throws UnsupportedOperationException if the OS is not supported by Minecraft
     */
    static Platform current() {
        String system = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String name;
        if (system.startsWith("windows")) {
            name = "windows";
        } else if (system.startsWith("mac") || system.startsWith("darwin")) {
            name = "osx";
        } else if (system.startsWith("linux")) {
            name = "linux";
        } else {
            throw new UnsupportedOperationException("Unsupported Minecraft platform: " + system);
        }
        return new Platform(name, System.getProperty("os.version"), System.getProperty("os.arch"));
    }

    /**
     * Matches a value against a regular expression from Minecraft metadata.
     *
     * @param pattern the pattern; {@code null} matches anything
     * @param actual  the actual value
     * @return whether the pattern matches the value
     * @throws IOException if the pattern is not a valid regular expression
     */
    private static boolean matchesPattern(String pattern, String actual) throws IOException {
        try {
            return pattern == null || Pattern.compile(pattern).matcher(actual).matches();
        } catch (PatternSyntaxException exception) {
            throw new IOException("Invalid Minecraft platform rule: " + pattern, exception);
        }
    }

    /**
     * Checks that every expected feature flag matches the actual flags.
     * A flag missing from the actual map counts as {@code false}.
     *
     * @param expected expected feature flags; {@code null} matches anything
     * @param actual   actual feature flags
     * @return whether the expected flags are satisfied
     */
    private static boolean matchesFeatures(Map<String, Boolean> expected, Map<String, Boolean> actual) {
        return expected == null || expected.entrySet().stream().allMatch(entry ->
                actual.getOrDefault(entry.getKey(), false).equals(entry.getValue()));
    }

    /**
     * Returns the bitness used by Minecraft native library classifiers.
     *
     * @return {@code "64"} or {@code "32"}
     */
    String bits() {
        return architecture.contains("64") ? "64" : "32";
    }

    /**
     * Evaluates a list of Minecraft platform rules for this platform.
     *
     * @param rules    the rules; {@code null} means the entry applies to every platform
     * @param features feature flags to evaluate (e.g. {@code has_custom_resolution})
     * @return whether this platform is allowed
     * @throws IOException if a rule has an invalid pattern or unknown action
     */
    boolean allows(List<Metadata.Rule> rules, Map<String, Boolean> features) throws IOException {
        if (rules == null) {
            return true;
        }
        boolean allowed = false;
        for (Metadata.Rule rule : rules) {
            if (matches(rule.os()) && matchesFeatures(rule.features(), features)) {
                allowed = switch (rule.action()) {
                    case "allow" -> true;
                    case "disallow" -> false;
                    default -> throw new IOException("Unknown Minecraft rule action: " + rule.action());
                };
            }
        }
        return allowed;
    }

    /**
     * Checks whether an OS rule applies to this platform.
     *
     * @param os the OS rule; {@code null} matches any OS
     * @return whether the rule applies
     * @throws IOException if a version or architecture pattern is invalid
     */
    private boolean matches(Metadata.OperatingSystem os) throws IOException {
        return os == null || ((os.name() == null || os.name().equals(name))
                && matchesPattern(os.version(), version)
                && matchesPattern(os.arch(), architecture));
    }
}
