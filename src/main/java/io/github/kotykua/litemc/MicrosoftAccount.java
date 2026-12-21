package io.github.kotykua.litemc;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.util.Set;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static io.github.kotykua.litemc.Metadata.required;

/**
 * A Microsoft (Xbox / MSA) account for Minecraft: Java Edition.
 *
 * <p>Logging in exchanges an OAuth authorization code for tokens and runs the Xbox Live
 * and Minecraft services exchanges. The flow opens (or reports) an authorization URL and
 * waits for the browser to finish the sign-in.
 *
 * <p>Before using it, register an Azure AD application at
 * <a href="https://portal.azure.com/#/create/Microsoft.Identity.Splash">portal.azure.com</a>
 * of type <em>Mobile and desktop applications</em>, with no client secret, and with
 * delegated permissions {@code XboxLive.signin} and {@code offline_access}. The Xbox Live
 * and Minecraft service tokens are then granted by the consent screen during the first
 * login.
 *
 * <p>The interactive login requires a client ID: pass it to
 * {@link #login(String, java.util.function.Consumer)}. Accounts are saved as JSON files; see {@link #save} and {@link #load}.
 */
public final class MicrosoftAccount {
    private static final Gson JSON = new Gson();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

    private static final String MSA_AUTHORIZE = "https://login.microsoftonline.com/consumers/oauth2/v2.0/authorize";
    private static final String MSA_TOKEN = "https://login.microsoftonline.com/consumers/oauth2/v2.0/token";
    private static final String XBL_AUTHENTICATE = "https://user.auth.xboxlive.com/user/authenticate";
    private static final String XSTS_AUTHORIZE = "https://xsts.auth.xboxlive.com/xsts/authorize";
    private static final String MINECRAFT_LOGIN = "https://api.minecraftservices.com/authentication/login_with_xbox";
    private static final String MINECRAFT_PROFILE = "https://api.minecraftservices.com/minecraft/profile";

    private static final String SCOPE = "XboxLive.signin offline_access";
    private static final long DEFAULT_LOGIN_TIMEOUT_MILLIS = TimeUnit.MINUTES.toMillis(5);
    /** Kept volatile and package-private so tests can shorten it instead of waiting minutes. */
    static volatile long LOGIN_TIMEOUT_MILLIS = DEFAULT_LOGIN_TIMEOUT_MILLIS;

    private final HttpClient http;
    private final String clientId;
    private final String username;
    private final String uuid;
    private final String accessToken;
    private final String refreshToken;
    private final String xuid;

    MicrosoftAccount(HttpClient http, String clientId, String username, String uuid,
                     String accessToken, String refreshToken, String xuid) {
        this.http = Objects.requireNonNull(http, "http");
        this.clientId = Objects.requireNonNull(clientId, "clientId");
        this.username = requireText(username, "Microsoft username");
        this.uuid = requireText(uuid, "Microsoft UUID");
        this.accessToken = requireText(accessToken, "Microsoft access token");
        this.refreshToken = requireText(refreshToken, "Microsoft refresh token");
        this.xuid = xuid == null ? "" : xuid;
    }

    /** Returns the Minecraft username of the account. */
    public String username() {
        return username;
    }

    /** Returns the account UUID as reported by the Minecraft profile. */
    public String uuid() {
        return uuid;
    }

    /** Returns the Minecraft access token. */
    public String accessToken() {
        return accessToken;
    }

    /** Returns the Microsoft (MSA) refresh token used to refresh the account. */
    public String refreshToken() {
        return refreshToken;
    }

    /** Returns the Xbox Live user ID, or an empty string when unavailable. */
    public String xuid() {
        return xuid;
    }

    /** Logs into a Microsoft account interactively, opening (or reporting) the browser URL. */
    public static MicrosoftAccount login(String clientId, Consumer<MicrosoftLoginProgress> listener)
            throws IOException, InterruptedException {
        return login(httpClient(), clientId, listener);
    }

    /**
     * Logs into a Microsoft account using the given HTTP client, as for tests.
     */
    static MicrosoftAccount login(HttpClient http, String clientId,
                                  Consumer<MicrosoftLoginProgress> listener)
            throws IOException, InterruptedException {
        Objects.requireNonNull(http, "http");
        Objects.requireNonNull(clientId, "clientId");
        Objects.requireNonNull(listener, "listener");
        String verifier = pkceVerifier();
        String challenge = pkceChallenge(verifier);
        String state = randomString();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 50);
        CompletableFuture<String> authorizationCode = new CompletableFuture<>();
        server.createContext("/", exchange -> {
            try (exchange) {
                Map<String, String> params = parseQuery(exchange.getRequestURI().getQuery());
                IOException failure = null;
                String authorizedCode = null;
                byte[] page = AUTHORIZATION_PAGE;
                int status = 200;
                if (!Objects.equals(state, params.get("state"))) {
                    page = "Unknown authorization state.".getBytes(StandardCharsets.UTF_8);
                    status = 400;
                } else {
                    String error = params.get("error");
                    String code = params.get("code");
                    if (error != null) {
                        failure = new IOException("Microsoft authorization failed: "
                                + error + (params.get("error_description") != null
                                        ? ": " + params.get("error_description") : ""));
                    } else if (code == null || code.isEmpty()) {
                        failure = new IOException("Microsoft authorization returned no code");
                    } else {
                        authorizedCode = code;
                    }
                }
                exchange.sendResponseHeaders(status, page.length);
                exchange.getResponseBody().write(page);
                // Unblock the login flow only after the response has been written; otherwise stopping
                // the server in the finally block would abort the response mid-flight.
                if (failure != null) {
                    authorizationCode.completeExceptionally(failure);
                } else if (authorizedCode != null) {
                    authorizationCode.complete(authorizedCode);
                }
            } catch (IOException ignored) {
                // The browser may abort before the page is written.
            }
        });
        server.start();
        try {
            String redirectUri = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
            URI authorize = uri(MSA_AUTHORIZE, Map.of(
                    "client_id", clientId,
                    "response_type", "code",
                    "redirect_uri", redirectUri,
                    "scope", SCOPE,
                    "state", state,
                    "code_challenge", challenge,
                    "code_challenge_method", "S256",
                    "prompt", "select_account"));
            listener.accept(new MicrosoftLoginProgress(MicrosoftLoginProgress.Stage.BROWSER_URL, authorize));
            openBrowser(authorize);
            listener.accept(new MicrosoftLoginProgress(MicrosoftLoginProgress.Stage.WAITING_FOR_AUTHORIZATION, null));
            String code;
            try {
                code = authorizationCode.get(LOGIN_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
            } catch (TimeoutException timeout) {
                throw new IOException("Timed out waiting for Microsoft authorization in the browser", timeout);
            } catch (ExecutionException failure) {
                throw new IOException("Microsoft authorization failed", failure.getCause());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw interrupted;
            }
            listener.accept(new MicrosoftLoginProgress(MicrosoftLoginProgress.Stage.EXCHANGING_TOKENS, null));
            Tokens tokens = readTokens(post(http, URI.create(MSA_TOKEN), form(Map.of(
                    "client_id", clientId,
                    "scope", SCOPE,
                    "code", code,
                    "redirect_uri", redirectUri,
                    "grant_type", "authorization_code",
                    "code_verifier", verifier)), "application/x-www-form-urlencoded"));
            return exchange(http, clientId, tokens.access_token(), tokens.refresh_token(), listener);
        } finally {
            server.stop(0);
        }
    }

    /** Exchanges the stored refresh token for a new account. */
    public MicrosoftAccount refresh() throws IOException, InterruptedException {
        String body = form(Map.of(
                "client_id", clientId,
                "scope", SCOPE,
                "refresh_token", refreshToken,
                "grant_type", "refresh_token"));
        Tokens tokens = readTokens(post(http, URI.create(MSA_TOKEN), body, "application/x-www-form-urlencoded"));
        return exchange(http, clientId, tokens.access_token(), tokens.refresh_token(), null);
    }

    /**
     * Saves the account as a JSON file, so it can be reloaded later.
     * On POSIX systems the file is restricted to owner-only access (mode 600).
     */
    public void save(Path file) throws IOException {
        Objects.requireNonNull(file, "file");
        Stored stored = new Stored(username, uuid, accessToken, refreshToken, xuid, clientId);
        ArtifactStore.writeText(file, JSON.toJson(stored));
        restrictToOwner(file);
    }

    private static void restrictToOwner(Path file) throws IOException {
        try {
            Files.setPosixFilePermissions(file, Set.of(PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE));
        } catch (UnsupportedOperationException ignored) {
            // Файлові системи без POSIX-прав (наприклад, Windows) не потребують mode 600.
        }
    }

    /** Loads a saved account from a JSON file. */
    public static MicrosoftAccount load(Path file) throws IOException {
        Objects.requireNonNull(file, "file");
        Stored stored;
        try {
            stored = JSON.fromJson(Files.readString(file), Stored.class);
        } catch (JsonSyntaxException | IllegalStateException failure) {
            throw new IOException("Invalid Microsoft account file: " + file, failure);
        }
        if (stored == null || stored.username == null || stored.uuid == null || stored.accessToken == null
                || stored.refreshToken == null || stored.clientId == null) {
            throw new IOException("Incomplete Microsoft account file: " + file);
        }
        return new MicrosoftAccount(httpClient(), stored.clientId, stored.username, stored.uuid,
                stored.accessToken, stored.refreshToken, stored.xuid);
    }

    // --- token exchange ---

    private static MicrosoftAccount exchange(HttpClient http, String clientId, String msaAccessToken,
                                             String msaRefreshToken,
                                             Consumer<MicrosoftLoginProgress> listener)
            throws IOException, InterruptedException {
        String xblJson = post(http, URI.create(XBL_AUTHENTICATE), json(Map.of(
                "Properties", Map.of("AuthMethod", "RPS", "SiteName", "user.auth.xboxlive.com",
                        "RpsTicket", "d=" + msaAccessToken),
                "RelyingParty", "http://auth.xboxlive.com",
                "TokenType", "JWT")), "application/json");
        Xbl xbl = parse(xblJson, Xbl.class);
        String xblToken = required(xbl.token(), "XBL token");
        String userHash = required(xbl.displayClaims().xui().get(0).uhs(), "XBL user hash");

        String xstsJson = post(http, URI.create(XSTS_AUTHORIZE), json(Map.of(
                "Properties", Map.of("SandboxId", "RETAIL", "UserTokens", List.of(xblToken)),
                "RelyingParty", "rp://api.minecraftservices.com/",
                "TokenType", "JWT")), "application/json");
        Xsts xsts = parse(xstsJson, Xsts.class);
        String xstsToken = required(xsts.token(), "XSTS token");
        String xuid = "";
        if (xsts.displayClaims() != null && !xsts.displayClaims().xui().isEmpty()) {
            xuid = xsts.displayClaims().xui().get(0).xid() == null ? "" : xsts.displayClaims().xui().get(0).xid();
        }

        String mcJson = post(http, URI.create(MINECRAFT_LOGIN), json(Map.of(
                "identityToken", "XBL3.0 x=" + userHash + ";" + xstsToken)), "application/json");
        MinecraftTokens mcTokens = parse(mcJson, MinecraftTokens.class);
        String accessToken = required(mcTokens.access_token(), "Minecraft access token");

        String profileJson = get(http, URI.create(MINECRAFT_PROFILE), "Bearer " + accessToken);
        Profile profile = parse(profileJson, Profile.class);
        if ("NOT_FOUND".equals(profile.error())) {
            throw new IOException("Microsoft account does not own Minecraft: Java Edition");
        }
        String username = required(profile.name(), "Minecraft profile name");
        String uuid = required(profile.id(), "Minecraft profile UUID");
        if (listener != null) {
            listener.accept(new MicrosoftLoginProgress(MicrosoftLoginProgress.Stage.PROFILE, null));
        }
        return new MicrosoftAccount(http, clientId, username, uuid, accessToken, msaRefreshToken, xuid);
    }

    // --- HTTP helpers ---

    private static String post(HttpClient http, URI uri, String body, String contentType)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", contentType)
                .header("Accept", "application/json")
                .header("User-Agent", "LiteMC/1.0")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new IOException("POST " + uri + " failed with HTTP " + response.statusCode() + ": "
                    + response.body());
        }
        return response.body();
    }

    private static String get(HttpClient http, URI uri, String authorization)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", authorization)
                .header("Accept", "application/json")
                .header("User-Agent", "LiteMC/1.0")
                .GET()
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new IOException("GET " + uri + " failed with HTTP " + response.statusCode() + ": "
                    + response.body());
        }
        return response.body();
    }

    private static Tokens readTokens(String json) throws IOException {
        Tokens tokens = parse(json, Tokens.class);
        if (tokens.error() != null) {
            throw new IOException("Microsoft token exchange failed: " + tokens.error()
                    + (tokens.error_description() != null ? ": " + tokens.error_description() : ""));
        }
        return tokens;
    }

    private static <T> T parse(String json, Class<T> type) throws IOException {
        try {
            return JSON.fromJson(json, type);
        } catch (JsonSyntaxException failure) {
            throw new IOException("Invalid Microsoft response: " + json, failure);
        }
    }

    // --- PKCE / state helpers ---

    private static String pkceVerifier() {
        return BASE64_URL.encodeToString(randomBytes(96));
    }

    private static String pkceChallenge(String verifier) throws IOException {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            return BASE64_URL.encodeToString(sha256.digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IOException("SHA-256 is unavailable", failure);
        }
    }

    private static String randomString() {
        return BASE64_URL.encodeToString(randomBytes(16));
    }

    private static byte[] randomBytes(int count) {
        byte[] bytes = new byte[count];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private static void openBrowser(URI url) {
        try {
            java.awt.Desktop.getDesktop().browse(url);
        } catch (Exception ignored) {
            // The listener still receives the URL via the BROWSER_URL stage.
        }
    }

    // --- request building helpers ---

    private static String form(Map<String, String> parameters) {
        return parameters.entrySet().stream()
                .map(entry -> URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    private static String json(Map<String, Object> object) {
        return JSON.toJson(object);
    }

    private static Map<String, String> parseQuery(String query) {
        Map<String, String> params = new LinkedHashMap<>();
        if (query == null || query.isEmpty()) {
            return params;
        }
        for (String pair : query.split("&")) {
            int index = pair.indexOf('=');
            String key = index < 0 ? pair : pair.substring(0, index);
            String value = index < 0 ? "" : pair.substring(index + 1);
            params.put(URLDecoder.decode(key, StandardCharsets.UTF_8), URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
        return params;
    }

    private static URI uri(String base, Map<String, String> parameters) {
        StringBuilder encoded = new StringBuilder(base).append('?');
        boolean first = true;
        for (Map.Entry<String, String> entry : parameters.entrySet()) {
            if (first) {
                first = false;
            } else {
                encoded.append('&');
            }
            encoded.append(entry.getKey()).append('=')
                    .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
        }
        return URI.create(encoded.toString());
    }

    private static final byte[] AUTHORIZATION_PAGE = "Authorization complete - you may close this page."
            .getBytes(StandardCharsets.UTF_8);

    // --- nested response records ---

    record Tokens(String access_token, String refresh_token, String error, String error_description) {}

    record Xbl(String Token, XblClaims DisplayClaims) {
        String token() {
            return Token;
        }

        XblClaims displayClaims() {
            return DisplayClaims;
        }
    }

    record XblClaims(List<Xui> xui) {}

    record Xui(String uhs, String xid) {}

    record Xsts(String Token, XstsClaims DisplayClaims) {
        String token() {
            return Token;
        }

        XstsClaims displayClaims() {
            return DisplayClaims;
        }
    }

    record XstsClaims(List<Xui> xui) {}

    record MinecraftTokens(String access_token) {}

    record Profile(String id, String name, String error) {}

    record Stored(String username, String uuid, String accessToken, String refreshToken, String xuid, String clientId) {}

    // --- misc ---

    private static String requireText(String value, String what) {
        if (value == null) {
            throw new IllegalStateException("Microsoft account is missing " + what);
        }
        return value;
    }

    static HttpClient httpClient() {
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }
}
