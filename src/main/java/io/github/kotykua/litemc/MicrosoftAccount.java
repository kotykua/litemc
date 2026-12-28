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
 * A logged-in Microsoft (MSA/Xbox/Minecraft) account and the interactive
 * login flow behind it. Login opens a browser, runs a loopback OAuth2
 * redirect receiver, exchanges the authorization code through Xbox Live
 * (XBL, XSTS) for a Minecraft access token, and fetches the profile.
 * Accounts can be saved to disk and refreshed later with the refresh token.
 */
public final class MicrosoftAccount {
    /**
     * the shared JSON parser.
     */
    private static final Gson JSON = new Gson();
    /**
     * generates OAuth state values.
     */
    private static final SecureRandom RANDOM = new SecureRandom();
    /**
     * encodes values with URL-safe Base64 without padding.
     */
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

    /**
     * The Microsoft OAuth2 authorization endpoint.
     */
    private static final String MSA_AUTHORIZE = "https://login.microsoftonline.com/consumers/oauth2/v2.0/authorize";
    /**
     * The Microsoft OAuth2 token endpoint.
     */
    private static final String MSA_TOKEN = "https://login.microsoftonline.com/consumers/oauth2/v2.0/token";
    /**
     * The Xbox Live authentication endpoint.
     */
    private static final String XBL_AUTHENTICATE = "https://user.auth.xboxlive.com/user/authenticate";
    /**
     * The Xbox Live XSTS authorization endpoint.
     */
    private static final String XSTS_AUTHORIZE = "https://xsts.auth.xboxlive.com/xsts/authorize";
    /**
     * The Minecraft login-with-Xbox endpoint.
     */
    private static final String MINECRAFT_LOGIN = "https://api.minecraftservices.com/authentication/login_with_xbox";
    /**
     * The Minecraft profile endpoint.
     */
    private static final String MINECRAFT_PROFILE = "https://api.minecraftservices.com/minecraft/profile";

    /**
     * The OAuth2 scope used for login.
     */
    private static final String SCOPE = "XboxLive.signin offline_access";
    /**
     * Default timeout for the browser part of the login.
     */
    private static final long DEFAULT_LOGIN_TIMEOUT_MILLIS = TimeUnit.MINUTES.toMillis(5);
    /**
     * The page shown in the browser after authorization completes.
     */
    private static final byte[] AUTHORIZATION_PAGE = "Authorization complete - you may close this page."
            .getBytes(StandardCharsets.UTF_8);
    /**
     * Timeout for the browser part of the login; package-visible for tests.
     */
    static volatile long LOGIN_TIMEOUT_MILLIS = DEFAULT_LOGIN_TIMEOUT_MILLIS;
    /**
     * the HTTP client used for login requests.
     */
    private final HttpClient http;
    /**
     * the OAuth2 client ID.
     */
    private final String clientId;
    /**
     * the Microsoft account username.
     */
    private final String username;
    /**
     * the Minecraft profile UUID.
     */
    private final String uuid;
    /**
     * the Minecraft access token.
     */
    private final String accessToken;
    /**
     * the refresh token for obtaining new access tokens.
     */
    private final String refreshToken;
    /**
     * the Xbox Live user ID.
     */
    private final String xuid;

    /**
     * Creates an account object from login results.
     *
     * @param http         the HTTP client used for refreshing
     * @param clientId     the OAuth2 client ID used for the login
     * @param username     the Minecraft profile name
     * @param uuid         the Minecraft profile UUID
     * @param accessToken  the Minecraft access token
     * @param refreshToken the Microsoft refresh token
     * @param xuid         the Xbox user ID, or null
     */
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

    /**
     * Runs the interactive Microsoft login with a new HTTP client.
     *
     * @param clientId the OAuth2 client ID of the application
     * @param listener receives progress updates during login
     * @return the logged-in account
     * @throws IOException          if any step of the login fails
     * @throws InterruptedException if the thread is interrupted
     */
    public static MicrosoftAccount login(String clientId, Consumer<MicrosoftLoginProgress> listener)
            throws IOException, InterruptedException {
        return login(httpClient(), clientId, listener);
    }

    /**
     * Runs the interactive Microsoft login with the given HTTP client: opens
     * the browser with PKCE and a loopback redirect URI, waits for the
     * authorization code, then exchanges it for Minecraft tokens.
     *
     * @param http     the HTTP client used for all requests
     * @param clientId the OAuth2 client ID of the application
     * @param listener receives progress updates during login
     * @return the logged-in account
     * @throws IOException          if any step of the login fails
     * @throws InterruptedException if the thread is interrupted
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
                if (failure != null) {
                    authorizationCode.completeExceptionally(failure);
                } else if (authorizedCode != null) {
                    authorizationCode.complete(authorizedCode);
                }
            } catch (IOException ignored) {
            }
        });
        server.start();
        try {
            String redirectUri = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
            URI authorize = uri(Map.of(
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

    /**
     * Restricts a file's permissions to its owner (POSIX only, on a best-effort basis).
     *
     * @param file the file to restrict
     * @throws IOException if setting permissions fails
     */
    private static void restrictToOwner(Path file) throws IOException {
        try {
            Files.setPosixFilePermissions(file, Set.of(PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE));
        } catch (UnsupportedOperationException ignored) {
        }
    }

    /**
     * Loads a saved account from a JSON file written by {@link #save(Path)}.
     *
     * @param file the account file
     * @return the loaded account
     * @throws IOException if the file is invalid or incomplete
     */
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

    /**
     * Exchanges Microsoft tokens for Minecraft tokens through the Xbox Live
     * chain: MSA access token to XBL, XBL to XSTS, XSTS to Minecraft, then
     * fetches the profile (which also verifies the account owns the game).
     *
     * @param http            the HTTP client
     * @param clientId        the OAuth2 client ID
     * @param msaAccessToken  the Microsoft access token
     * @param msaRefreshToken the Microsoft refresh token
     * @param listener        receives progress updates, may be null
     * @return the logged-in account
     * @throws IOException          if any step of the exchange fails
     * @throws InterruptedException if the thread is interrupted
     */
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
        String xblToken = required(xbl.Token(), "XBL token");
        String userHash = required(xbl.DisplayClaims().xui().get(0).uhs(), "XBL user hash");

        String xstsJson = post(http, URI.create(XSTS_AUTHORIZE), json(Map.of(
                "Properties", Map.of("SandboxId", "RETAIL", "UserTokens", List.of(xblToken)),
                "RelyingParty", "rp://api.minecraftservices.com/",
                "TokenType", "JWT")), "application/json");
        Xsts xsts = parse(xstsJson, Xsts.class);
        String xstsToken = required(xsts.Token(), "XSTS token");
        String xuid = "";
        if (xsts.DisplayClaims() != null && !xsts.DisplayClaims().xui().isEmpty()) {
            xuid = xsts.DisplayClaims().xui().get(0).xid() == null ? "" : xsts.DisplayClaims().xui().get(0).xid();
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

    /**
     * Sends a POST request and returns the response body.
     *
     * @param http        the HTTP client
     * @param uri         the request URI
     * @param body        the request body
     * @param contentType the request content type
     * @return the response body
     * @throws IOException          if the request fails or returns a non-200 status
     * @throws InterruptedException if the thread is interrupted
     */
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

    /**
     * Sends a GET request with an Authorization header and returns the body.
     *
     * @param http          the HTTP client
     * @param uri           the request URI
     * @param authorization the Authorization header value
     * @return the response body
     * @throws IOException          if the request fails or returns a non-200 status
     * @throws InterruptedException if the thread is interrupted
     */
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

    /**
     * Parses a Microsoft token response, translating OAuth error fields.
     *
     * @param json the response body
     * @return the parsed tokens
     * @throws IOException if the JSON is invalid or the response is an error
     */
    private static Tokens readTokens(String json) throws IOException {
        Tokens tokens = parse(json, Tokens.class);
        if (tokens.error() != null) {
            throw new IOException("Microsoft token exchange failed: " + tokens.error()
                    + (tokens.error_description() != null ? ": " + tokens.error_description() : ""));
        }
        return tokens;
    }

    /**
     * Parses a JSON response, converting syntax errors into IOExceptions.
     *
     * @param json the response body
     * @param type the target type
     * @param <T>  the target type
     * @return the parsed value
     * @throws IOException if the JSON is invalid
     */
    private static <T> T parse(String json, Class<T> type) throws IOException {
        try {
            return JSON.fromJson(json, type);
        } catch (JsonSyntaxException failure) {
            throw new IOException("Invalid Microsoft response: " + json, failure);
        }
    }

    /**
     * Generates a random PKCE code verifier.
     *
     * @return the verifier string
     */
    private static String pkceVerifier() {
        return BASE64_URL.encodeToString(randomBytes(96));
    }

    /**
     * Computes the S256 PKCE code challenge for a verifier.
     *
     * @param verifier the code verifier
     * @return the challenge string
     * @throws IOException if SHA-256 is unavailable
     */
    private static String pkceChallenge(String verifier) throws IOException {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            return BASE64_URL.encodeToString(sha256.digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IOException("SHA-256 is unavailable", failure);
        }
    }

    /**
     * Generates a random URL-safe string (used for the OAuth state).
     *
     * @return the random string
     */
    private static String randomString() {
        return BASE64_URL.encodeToString(randomBytes(16));
    }

    /**
     * Generates random bytes.
     *
     * @param count the number of bytes
     * @return the random bytes
     */
    private static byte[] randomBytes(int count) {
        byte[] bytes = new byte[count];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    /**
     * Opens a URL in the system browser, ignoring failures.
     *
     * @param url the URL to open
     */
    private static void openBrowser(URI url) {
        try {
            java.awt.Desktop.getDesktop().browse(url);
        } catch (Exception ignored) {
        }
    }

    /**
     * Encodes parameters as URL-encoded form data.
     *
     * @param parameters the parameters
     * @return the form body
     */
    private static String form(Map<String, String> parameters) {
        return parameters.entrySet().stream()
                .map(entry -> URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    /**
     * Serializes an object to JSON.
     *
     * @param object the object
     * @return the JSON string
     */
    private static String json(Map<String, Object> object) {
        return JSON.toJson(object);
    }

    /**
     * Parses a URL query string into a parameter map.
     *
     * @param query the query string, or null
     * @return the parameters
     */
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

    /**
     * Builds a URI from the authorization base URL and encoded query parameters.
     *
     * @param parameters the query parameters
     * @return the encoded URI
     */
    private static URI uri(Map<String, String> parameters) {
        StringBuilder encoded = new StringBuilder(MSA_AUTHORIZE).append('?');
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

    /**
     * Checks that a text field is present.
     *
     * @param value the value
     * @param what  a human-readable description used in the error
     * @return the value
     * @throws IllegalStateException if the value is null
     */
    private static String requireText(String value, String what) {
        if (value == null) {
            throw new IllegalStateException("Microsoft account is missing " + what);
        }
        return value;
    }

    /**
     * Creates the HTTP client used for Microsoft authentication: 10-second
     * connect timeout, redirects enabled.
     *
     * @return the HTTP client
     */
    static HttpClient httpClient() {
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /**
     * The Minecraft profile name.
     *
     * @return the username
     */
    public String username() {
        return username;
    }

    /**
     * The Minecraft profile UUID (with dashes).
     *
     * @return the UUID string
     */
    public String uuid() {
        return uuid;
    }

    /**
     * The Minecraft access token.
     *
     * @return the access token
     */
    public String accessToken() {
        return accessToken;
    }

    /**
     * The Microsoft refresh token.
     *
     * @return the refresh token
     */
    public String refreshToken() {
        return refreshToken;
    }

    /**
     * The Xbox user ID, or an empty string if none.
     *
     * @return the xuid
     */
    public String xuid() {
        return xuid;
    }

    /**
     * Refreshes the stored tokens and returns a new account object. The
     * old object is unchanged.
     *
     * @return a new account with fresh tokens
     * @throws IOException          if the refresh fails
     * @throws InterruptedException if the thread is interrupted
     */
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
     * Saves the account to a JSON file (atomically, readable only by the
     * owner where supported). Load it back with {@link #load(Path)}.
     *
     * @param file the target file
     * @throws IOException if the file cannot be written
     */
    public void save(Path file) throws IOException {
        Objects.requireNonNull(file, "file");
        Stored stored = new Stored(username, uuid, accessToken, refreshToken, xuid, clientId);
        ArtifactStore.writeText(file, JSON.toJson(stored));
        restrictToOwner(file);
    }

    /**
     * A Microsoft token response.
     *
     * @param access_token      the access token
     * @param refresh_token     the refresh token
     * @param error             the OAuth error code, if the response is an error
     * @param error_description the OAuth error description
     */
    record Tokens(String access_token, String refresh_token, String error, String error_description) {
    }

    /**
     * An Xbox Live authentication response.
     *
     * @param Token         the XBL token
     * @param DisplayClaims the display claims (user hash)
     */
    record Xbl(String Token, XblClaims DisplayClaims) {
    }

    /**
     * The display claims of an Xbox Live response.
     *
     * @param xui the user info claims
     */
    record XblClaims(List<Xui> xui) {
    }

    /**
     * A single user info claim: user hash and Xbox user ID.
     *
     * @param uhs the user hash
     * @param xid the Xbox user ID
     */
    record Xui(String uhs, String xid) {
    }

    /**
     * An XSTS authorization response.
     *
     * @param Token         the XSTS token
     * @param DisplayClaims the display claims (xuid)
     */
    record Xsts(String Token, XstsClaims DisplayClaims) {
    }

    /**
     * The display claims of an XSTS response.
     *
     * @param xui the user info claims
     */
    record XstsClaims(List<Xui> xui) {
    }

    /**
     * A Minecraft login-with-Xbox response.
     *
     * @param access_token the Minecraft access token
     */
    record MinecraftTokens(String access_token) {
    }

    /**
     * A Minecraft profile response.
     *
     * @param id    the profile UUID
     * @param name  the profile name
     * @param error the error code, e.g. {@code NOT_FOUND} when the account does not own the game
     */
    record Profile(String id, String name, String error) {
    }

    /**
     * The JSON representation of a saved account.
     *
     * @param username     the Minecraft profile name
     * @param uuid         the Minecraft profile UUID
     * @param accessToken  the Minecraft access token
     * @param refreshToken the Microsoft refresh token
     * @param xuid         the Xbox user ID
     * @param clientId     the OAuth2 client ID used for the login
     */
    record Stored(String username, String uuid, String accessToken, String refreshToken, String xuid, String clientId) {
    }
}
