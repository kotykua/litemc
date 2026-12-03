package io.github.kotykua.litemc;

import java.io.IOException;
import java.util.regex.Pattern;

record MavenArtifact(String group, String artifact, String version, String classifier, String extension) {
    private static final Pattern PART = Pattern.compile("[A-Za-z0-9_+.-]+");

    static MavenArtifact parse(String coordinate) throws IOException {
        String[] extensionParts = Metadata.required(coordinate, "library coordinate").split("@", -1);
        String[] parts = extensionParts[0].split(":", -1);
        if (extensionParts.length > 2 || parts.length < 3 || parts.length > 4) {
            throw new IOException("Invalid Maven coordinate: " + coordinate);
        }
        for (String part : parts) {
            if (!validPart(part)) {
                throw new IOException("Invalid Maven coordinate: " + coordinate);
            }
        }
        String extension = extensionParts.length == 2 ? extensionParts[1] : "jar";
        if (!validPart(extension)) {
            throw new IOException("Invalid Maven extension: " + extension);
        }
        return new MavenArtifact(parts[0], parts[1], parts[2], parts.length == 4 ? parts[3] : "", extension);
    }

    String path() {
        String suffix = classifier.isEmpty() ? "" : "-" + classifier;
        return group.replace('.', '/') + "/" + artifact + "/" + version + "/"
                + artifact + "-" + version + suffix + "." + extension;
    }

    String key() {
        return group + ":" + artifact + ":" + classifier + "@" + extension;
    }

    private static boolean validPart(String part) {
        return PART.matcher(part).matches() && !part.equals(".") && !part.equals("..");
    }
}
