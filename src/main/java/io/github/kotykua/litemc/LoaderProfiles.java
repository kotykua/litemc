package io.github.kotykua.litemc;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class LoaderProfiles {
    private LoaderProfiles() {
    }

    static Metadata.Client merge(Metadata.Client vanilla, Metadata.Client loader, Platform platform) throws IOException {
        if (!vanilla.id().equals(loader.inheritsFrom())) {
            throw new IOException("Loader profile requires Minecraft " + loader.inheritsFrom()
                    + ", requested " + vanilla.id());
        }

        var libraries = new ArrayList<Metadata.Library>();
        var replacements = new HashSet<String>();
        for (Metadata.Library library : Metadata.required(loader.libraries(), "loader libraries")) {
            if (platform.allows(library.rules(), Map.of())) {
                libraries.add(library);
                replacements.add(MavenArtifact.parse(library.name()).key());
            }
        }
        for (Metadata.Library library : Metadata.required(vanilla.libraries(), "Minecraft libraries")) {
            if (!replacements.contains(MavenArtifact.parse(library.name()).key())) {
                libraries.add(library);
            }
        }

        String legacy = loader.minecraftArguments();
        List<JsonElement> jvm = concatenate(jvm(vanilla), jvm(loader));
        List<JsonElement> game = null;
        if (legacy == null) {
            List<JsonElement> extraGame = game(loader);
            if (game(vanilla) == null && extraGame == null) {
                legacy = vanilla.minecraftArguments();
            } else {
                game = concatenate(game(vanilla), extraGame);
                if (vanilla.minecraftArguments() != null && game(vanilla) == null) {
                    var base = new ArrayList<JsonElement>();
                    for (String value : vanilla.minecraftArguments().strip().split("\\s+")) {
                        if (!value.isEmpty()) {
                            base.add(new JsonPrimitive(value));
                        }
                    }
                    game = concatenate(base, extraGame);
                }
            }
        }

        var logging = new HashMap<String, Metadata.Logging>();
        if (vanilla.logging() != null) {
            logging.putAll(vanilla.logging());
        }
        if (loader.logging() != null) {
            logging.putAll(loader.logging());
        }
        return new Metadata.Client(Metadata.required(loader.id(), "loader version ID"),
                Objects.requireNonNullElse(loader.type(), vanilla.type()),
                Metadata.required(loader.mainClass(), "loader main class"), vanilla.downloads(), vanilla.assetIndex(),
                libraries, logging, loader.javaVersion() == null ? vanilla.javaVersion() : loader.javaVersion(),
                new Metadata.Arguments(jvm, game), legacy, vanilla.id());
    }

    private static List<JsonElement> jvm(Metadata.Client client) {
        return client.arguments() == null ? null : client.arguments().jvm();
    }

    private static List<JsonElement> game(Metadata.Client client) {
        return client.arguments() == null ? null : client.arguments().game();
    }

    private static List<JsonElement> concatenate(List<JsonElement> base, List<JsonElement> extra) {
        if (base == null) {
            return extra;
        }
        if (extra == null) {
            return base;
        }
        var merged = new ArrayList<>(base);
        merged.addAll(extra);
        return merged;
    }
}
