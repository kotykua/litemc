package io.github.kotykua.litemc;

import java.util.Objects;

/**
 * A CurseForge project.
 *
 * @param id project ID
 * @param name project name
 * @param slug project slug
 * @param gameId the CurseForge game ID (Minecraft is 432)
 * @param classId the CurseForge class ID of the project
 */
public record CurseForgeProject(String id, String name, String slug, long gameId, long classId) {
    /**
     * Creates a project, validating the required fields.
     */
    public CurseForgeProject {
        id = Objects.requireNonNull(id, "project ID");
        name = Objects.requireNonNull(name, "project name");
        slug = Objects.requireNonNull(slug, "project slug");
    }
}
