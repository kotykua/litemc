package io.github.kotykua.litemc;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

record Platform(String name, String version, String architecture) {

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

    String bits() {
        return architecture.contains("64") ? "64" : "32";
    }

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

    private boolean matches(Metadata.OperatingSystem os) throws IOException {
        return os == null || ((os.name() == null || os.name().equals(name))
                && matchesPattern(os.version(), version)
                && matchesPattern(os.arch(), architecture));
    }

    private static boolean matchesPattern(String pattern, String actual) throws IOException {
        try {
            return pattern == null || Pattern.compile(pattern).matcher(actual).matches();
        } catch (PatternSyntaxException exception) {
            throw new IOException("Invalid Minecraft platform rule: " + pattern, exception);
        }
    }

    private static boolean matchesFeatures(Map<String, Boolean> expected, Map<String, Boolean> actual) {
        return expected == null || expected.entrySet().stream().allMatch(entry ->
                actual.getOrDefault(entry.getKey(), false).equals(entry.getValue()));
    }
}
