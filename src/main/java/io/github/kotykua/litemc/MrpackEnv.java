package io.github.kotykua.litemc;

/**
 * The environment requirements of a modpack file.
 *
 * @param client the client requirement
 * @param server the server requirement
 */
public record MrpackEnv(String client, String server) {
}
