package io.github.kotykua.litemc;

import java.net.URI;

public record MicrosoftLoginProgress(MicrosoftLoginProgress.Stage stage, URI url) {
    public enum Stage {
        BROWSER_URL,
        WAITING_FOR_AUTHORIZATION,
        EXCHANGING_TOKENS,
        PROFILE
    }
}
