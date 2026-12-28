package io.github.kotykua.litemc;

import java.net.URI;

/**
 * Progress notification for the interactive Microsoft account login.
 *
 * @param stage the current stage of the login flow
 * @param url   the authorization URL, or {@code null} while no browser is open
 */
public record MicrosoftLoginProgress(MicrosoftLoginProgress.Stage stage, URI url) {

    /**
     * Stages of the Microsoft account login.
     */
    public enum Stage {
        /**
         * The system opened the browser with the Microsoft authorization page.
         */
        BROWSER_URL,
        /**
         * The user is completing the authorization in the browser.
         */
        WAITING_FOR_AUTHORIZATION,
        /**
         * Microsoft tokens are being exchanged for Minecraft tokens.
         */
        EXCHANGING_TOKENS,
        /**
         * The Minecraft profile is being fetched.
         */
        PROFILE
    }
}
