package optifine;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Installer implementation packaged into a generated OptiFine fixture JAR.
 */
public final class Installer {
    /**
     * Prevents instantiation.
     */
    private Installer() {
    }

    /**
     * Writes the OptiFine profile JSON into the given root directory.
     */
    public static void doInstall(File root) throws Exception {
        String id = "1.20.1-OptiFine_HD_U_I6";
        Path profile = root.toPath().resolve("versions").resolve(id).resolve(id + ".json");
        Files.createDirectories(profile.getParent());
        Files.writeString(profile, "{\"id\":\"" + id + "\",\"type\":\"release\",\"mainClass\":\"Main\",\"inheritsFrom\":\"1.20.1\",\"libraries\":[]}");
    }
}
