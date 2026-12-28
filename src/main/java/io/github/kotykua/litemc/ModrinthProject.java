package io.github.kotykua.litemc;

import java.util.Objects;

/**
 * A Modrinth project.
 *
 * @param id project ID
 * @param slug project slug
 * @param title project title
 * @param type project type (e.g. {@code mod}, {@code resourcepack})
 */
public record ModrinthProject(String id, String slug, String title, String type) {
    /**
     * Creates a project, validating the required fields.
     */
    public ModrinthProject {
        id = Objects.requireNonNull(id, "project ID");
        slug = Objects.requireNonNull(slug, "project slug");
        title = Objects.requireNonNull(title, "project title");
        type = Objects.requireNonNull(type, "project type");
    }
}
