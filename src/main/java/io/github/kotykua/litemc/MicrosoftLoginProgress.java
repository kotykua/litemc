package io.github.kotykua.litemc;

import java.net.URI;

/** Progress of an interactive Microsoft account login, reported to the listener. */
public record MicrosoftLoginProgress(MicrosoftLoginProgress.Stage stage, URI url) {

    /** Stages of the Microsoft login flow. */
    public enum Stage {
        /** The authorization URL that should be opened in a browser. */
        BROWSER_URL,
        /** Waiting for the user to complete the authorization in the browser. */
        WAITING_FOR_AUTHORIZATION,
        /** Exchanging the authorization code for Minecraft tokens via Xbox Live. */
        EXCHANGING_TOKENS,
        /** The Minecraft profile has been fetched and the account is ready to use. */
        PROFILE
    }
}
