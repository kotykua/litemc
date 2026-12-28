package io.github.kotykua.litemc;

import java.io.IOException;
import java.util.regex.Pattern;

/**
 * A parsed Maven coordinate, e.g. {@code group:artifact:version[:classifier][@extension]}.
 *
 * @param group      the group ID
 * @param artifact   the artifact ID
 * @param version    the version
 * @param classifier the classifier, or an empty string if absent
 * @param extension  the file extension, {@code jar} by default
 */
record MavenArtifact(String group, String artifact, String version, String classifier, String extension) {
    /**
     * matches a single Maven coordinate segment.
     */
    private static final Pattern PART = Pattern.compile("[A-Za-z0-9_+.-]+");

    /**
     * Parses a Maven coordinate.
     *
     * @param coordinate the coordinate string
     * @return the parsed coordinate
     * @throws IOException if the coordinate is invalid
     */
    static MavenArtifact parse(String coordinate) throws IOException {
        String[] extensionParts = Metadata.required(coordinate, "library coordinate").split("@", -1);
        String[] parts = extensionParts[0].split(":", -1);
        if (extensionParts.length > 2 || parts.length < 3 || parts.length > 4) {
            throw new IOException("Invalid Maven coordinate: " + coordinate);
        }
        for (String part : parts) {
            if (invalidPart(part)) {
                throw new IOException("Invalid Maven coordinate: " + coordinate);
            }
        }
        String extension = extensionParts.length == 2 ? extensionParts[1] : "jar";
        if (invalidPart(extension)) {
            throw new IOException("Invalid Maven extension: " + extension);
        }
        return new MavenArtifact(parts[0], parts[1], parts[2], parts.length == 4 ? parts[3] : "", extension);
    }

    /**
     * Checks that a coordinate part is invalid: it contains unsafe
     * characters or is a dot segment.
     *
     * @param part the coordinate part
     * @return whether the part is invalid
     */
    private static boolean invalidPart(String part) {
        return !PART.matcher(part).matches() || part.equals(".") || part.equals("..");
    }

    /**
     * Returns the repository path of the artifact file:
     * {@code group/as/path/artifact/version/artifact-version[-classifier].extension}.
     *
     * @return the Maven repository path
     */
    String path() {
        String suffix = classifier.isEmpty() ? "" : "-" + classifier;
        return group.replace('.', '/') + "/" + artifact + "/" + version + "/"
                + artifact + "-" + version + suffix + "." + extension;
    }

    /**
     * Returns a key that identifies the artifact regardless of version,
     * in the form {@code group:artifact:classifier@extension}.
     *
     * @return the artifact key
     */
    String key() {
        return group + ":" + artifact + ":" + classifier + "@" + extension;
    }
}
