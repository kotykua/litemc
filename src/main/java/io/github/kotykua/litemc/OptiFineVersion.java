package io.github.kotykua.litemc;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * An OptiFine version from the BMCLAPI catalog.
 *
 * @param minecraftVersion the Minecraft version this OptiFine version targets
 * @param type             the OptiFine build type, e.g. {@code release} or {@code preview}
 * @param patch            the OptiFine patch version
 * @param filename         the file name of the OptiFine installer, if provided
 * @param forge            additional build information (e.g. the word {@code forge}), may be null
 */
public record OptiFineVersion(String minecraftVersion, String type, String patch, String filename, String forge) {
    /**
     * detects preview/beta/alpha build tags.
     */
    private static final Pattern PREVIEW = Pattern.compile("pre|beta|alpha", Pattern.CASE_INSENSITIVE);

    /**
     * Creates a version, validating the required fields.
     */
    public OptiFineVersion {
        Objects.requireNonNull(minecraftVersion, "minecraftVersion");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(patch, "patch");
    }

    /**
     * Whether this build is a preview, beta, or alpha build.
     *
     * @return true if the patch version or file name indicates a preview build
     */
    public boolean isPreview() {
        return PREVIEW.matcher(patch).find() || (filename != null && filename.startsWith("preview_"));
    }
}
