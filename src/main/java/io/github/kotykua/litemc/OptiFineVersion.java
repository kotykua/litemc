package io.github.kotykua.litemc;

import java.util.Objects;
import java.util.regex.Pattern;

public record OptiFineVersion(String minecraftVersion, String type, String patch, String filename, String forge) {
    private static final Pattern PREVIEW = Pattern.compile("pre|beta|alpha", Pattern.CASE_INSENSITIVE);

    public OptiFineVersion {
        Objects.requireNonNull(minecraftVersion, "minecraftVersion");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(patch, "patch");
    }

    public boolean isPreview() {
        return PREVIEW.matcher(patch).find() || (filename != null && filename.startsWith("preview_"));
    }
}
