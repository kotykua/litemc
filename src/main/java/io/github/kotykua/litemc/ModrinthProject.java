package io.github.kotykua.litemc;

import java.util.Objects;

public record ModrinthProject(String id, String slug, String title, String type) {
    public ModrinthProject {
        id = Objects.requireNonNull(id, "project ID");
        slug = Objects.requireNonNull(slug, "project slug");
        title = Objects.requireNonNull(title, "project title");
        type = Objects.requireNonNull(type, "project type");
    }
}
