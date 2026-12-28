package fixtures;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Standalone fixture copied into generated Forge installer JARs by ThirdPartyInstallerTest.
 */
public final class ForgeInstallerFixture {
    /**
     * Prevents instantiation.
     */
    private ForgeInstallerFixture() {
    }

    /**
     * Writes the Forge profile JSON for the install directory given as the second argument.
     */
    public static void main(String[] args) throws Exception {
        if (args.length < 2 || !"--installClient".equals(args[0])) {
            System.exit(17);
        }
        String id = "1.20.1-forge-47.0.0";
        Path profile = Path.of(args[1], "versions", id, id + ".json");
        Files.createDirectories(profile.getParent());
        Files.writeString(profile, "{\"id\":\"" + id + "\",\"type\":\"release\",\"mainClass\":\"Main\",\"inheritsFrom\":\"1.20.1\",\"libraries\":[]}");
    }
}
