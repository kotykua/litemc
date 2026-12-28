package io.github.kotykua.litemc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class MicrosoftAccountTest {
    private static final URI MSA_TOKEN = URI.create("https://login.microsoftonline.com/consumers/oauth2/v2.0/token");
    private static final URI XBL = URI.create("https://user.auth.xboxlive.com/user/authenticate");
    private static final URI XSTS = URI.create("https://xsts.auth.xboxlive.com/xsts/authorize");
    private static final URI MC_LOGIN = URI.create("https://api.minecraftservices.com/authentication/login_with_xbox");
    private static final URI MC_PROFILE = URI.create("https://api.minecraftservices.com/minecraft/profile");

    @TempDir
    Path temp;

    private static HttpClient http() {
        return HttpClient.newHttpClient();
    }

    private static StubHttpClient.Reply ok(String body) {
        return StubHttpClient.Reply.ok(body.getBytes(StandardCharsets.UTF_8));
    }

    private static MicrosoftLoginProgress awaitStage(List<MicrosoftLoginProgress> progress,
                                                     MicrosoftLoginProgress.Stage stage) throws InterruptedException {
        for (int attempt = 0; attempt < 500; attempt++) {
            for (MicrosoftLoginProgress item : progress) {
                if (item.stage() == stage) {
                    return item;
                }
            }
            Thread.sleep(20L);
        }
        throw new AssertionError("Missing progress stage: " + stage);
    }

    private static boolean containsStage(List<MicrosoftLoginProgress> progress, MicrosoftLoginProgress.Stage stage) {
        return progress.stream().anyMatch(item -> item.stage() == stage);
    }

    private static String queryParam(String query, String name) {
        for (String pair : query.split("&")) {
            int index = pair.indexOf('=');
            String key = index < 0 ? pair : pair.substring(0, index);
            if (key.equals(name)) {
                return index < 0 ? "" : pair.substring(index + 1);
            }
        }
        throw new AssertionError("Missing query parameter: " + name);
    }

    @Test
    void loginExchangesCodeThroughXboxLiveAndFetchesProfile() throws Exception {
        AtomicInteger tokenCalls = new AtomicInteger();
        AtomicInteger mcLoginCalls = new AtomicInteger();
        StubHttpClient client = new StubHttpClient(request -> {
            if (request.uri().equals(MSA_TOKEN)) {
                int call = tokenCalls.incrementAndGet();
                if (call == 1) {
                    return ok("{\"access_token\":\"msa\",\"refresh_token\":\"refresh\"}");
                }
                return ok("{\"access_token\":\"msa-2\",\"refresh_token\":\"refresh-2\"}");
            }
            if (request.uri().equals(XBL)) {
                return ok("{\"Token\":\"xbl\",\"DisplayClaims\":{\"xui\":[{\"uhs\":\"uhs\"}]}}");
            }
            if (request.uri().equals(XSTS)) {
                return ok("{\"Token\":\"xsts\",\"DisplayClaims\":{\"xui\":[{\"uhs\":\"uhs\",\"xid\":\"42\"}]}}");
            }
            if (request.uri().equals(MC_LOGIN)) {
                mcLoginCalls.incrementAndGet();
                return ok("{\"access_token\":\"mc\"}");
            }
            if (request.uri().equals(MC_PROFILE)) {
                return ok("{\"id\":\"11111111-2222-3333-4444-555555555555\",\"name\":\"Player\"}");
            }
            return StubHttpClient.Reply.status(404);
        });

        List<MicrosoftLoginProgress> progress = Collections.synchronizedList(new ArrayList<>());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<MicrosoftAccount> future = executor.submit(() ->
                MicrosoftAccount.login(client, "test-client", progress::add));
        try {
            MicrosoftLoginProgress browser = awaitStage(progress, MicrosoftLoginProgress.Stage.BROWSER_URL);
            URI authorize = browser.url();
            assertNotNull(authorize);
            String query = authorize.getQuery();
            assertTrue(query.contains("client_id=test-client"));
            assertTrue(query.contains("response_type=code"));
            assertTrue(query.contains("code_challenge_method=S256"));
            String state = queryParam(query, "state");
            URI redirectUri = URI.create(queryParam(query, "redirect_uri"));
            assertTrue(redirectUri.toString().startsWith("http://127.0.0.1:"));

            HttpClient browserClient = HttpClient.newHttpClient();
            URI hit = URI.create("http://127.0.0.1:" + redirectUri.getPort() + "/?code=auth-code-123&state=" + state);
            HttpResponse<String> hitResponse = browserClient.send(HttpRequest.newBuilder(hit).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, hitResponse.statusCode());
            assertTrue(hitResponse.body().contains("Authorization complete"));

            MicrosoftAccount account = future.get(30, TimeUnit.SECONDS);
            assertEquals("Player", account.username());
            assertEquals("11111111-2222-3333-4444-555555555555", account.uuid());
            assertEquals("mc", account.accessToken());
            assertEquals("refresh", account.refreshToken());
            assertEquals("42", account.xuid());

            assertTrue(containsStage(progress, MicrosoftLoginProgress.Stage.WAITING_FOR_AUTHORIZATION));
            assertTrue(containsStage(progress, MicrosoftLoginProgress.Stage.EXCHANGING_TOKENS));
            assertTrue(containsStage(progress, MicrosoftLoginProgress.Stage.PROFILE));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void authorizationErrorFromBrowserIsReported() throws Exception {
        StubHttpClient client = new StubHttpClient(request -> ok("{\"access_token\":\"mc\"}"));
        List<MicrosoftLoginProgress> progress = Collections.synchronizedList(new ArrayList<>());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<MicrosoftAccount> future = executor.submit(() ->
                MicrosoftAccount.login(client, "test-client", progress::add));
        try {
            MicrosoftLoginProgress browser = awaitStage(progress, MicrosoftLoginProgress.Stage.BROWSER_URL);
            String state = queryParam(browser.url().getQuery(), "state");
            URI redirectUri = URI.create(queryParam(browser.url().getQuery(), "redirect_uri"));

            HttpClient browserClient = HttpClient.newHttpClient();
            URI hit = URI.create("http://127.0.0.1:" + redirectUri.getPort()
                    + "/?error=access_denied&error_description=user+aborted&state=" + state);
            browserClient.send(HttpRequest.newBuilder(hit).GET().build(), HttpResponse.BodyHandlers.ofString());

            ExecutionException failure = assertThrows(ExecutionException.class, () -> future.get(30, TimeUnit.SECONDS));
            assertTrue(failure.getCause() instanceof IOException);
            Throwable root = failure.getCause();
            while (root.getCause() != null) {
                root = root.getCause();
            }
            assertTrue(root.getMessage().contains("access_denied"));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void refreshExchangesRefreshTokenForNewTokens() throws Exception {
        AtomicInteger tokenCalls = new AtomicInteger();
        StubHttpClient client = new StubHttpClient(request -> {
            if (request.uri().equals(MSA_TOKEN)) {
                if (tokenCalls.incrementAndGet() == 1) {
                    return ok("{\"access_token\":\"msa\",\"refresh_token\":\"refresh\"}");
                }
                return ok("{\"access_token\":\"msa-2\",\"refresh_token\":\"refresh-2\"}");
            }
            if (request.uri().equals(XBL)) {
                return ok("{\"Token\":\"xbl\",\"DisplayClaims\":{\"xui\":[{\"uhs\":\"uhs\"}]}}");
            }
            if (request.uri().equals(XSTS)) {
                return ok("{\"Token\":\"xsts\",\"DisplayClaims\":{\"xui\":[{\"uhs\":\"uhs\",\"xid\":\"42\"}]}}");
            }
            if (request.uri().equals(MC_LOGIN)) {
                return ok("{\"access_token\":\"mc\"}");
            }
            if (request.uri().equals(MC_PROFILE)) {
                return ok("{\"id\":\"11111111-2222-3333-4444-555555555555\",\"name\":\"Player\"}");
            }
            return StubHttpClient.Reply.status(404);
        });

        List<MicrosoftLoginProgress> progress = Collections.synchronizedList(new ArrayList<>());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<MicrosoftAccount> future = executor.submit(() ->
                MicrosoftAccount.login(client, "test-client", progress::add));
        try {
            MicrosoftLoginProgress browser = awaitStage(progress, MicrosoftLoginProgress.Stage.BROWSER_URL);
            String state = queryParam(browser.url().getQuery(), "state");
            URI redirectUri = URI.create(queryParam(browser.url().getQuery(), "redirect_uri"));
            HttpClient browserClient = HttpClient.newHttpClient();
            URI hit = URI.create("http://127.0.0.1:" + redirectUri.getPort() + "/?code=again&state=" + state);
            browserClient.send(HttpRequest.newBuilder(hit).GET().build(), HttpResponse.BodyHandlers.ofString());

            MicrosoftAccount account = future.get(30, TimeUnit.SECONDS);
            assertEquals(1, tokenCalls.get());
            MicrosoftAccount refreshed = account.refresh();
            assertEquals(2, tokenCalls.get());
            assertEquals("Player", refreshed.username());
            assertEquals("11111111-2222-3333-4444-555555555555", refreshed.uuid());
            assertEquals("mc", refreshed.accessToken());
            assertEquals("refresh-2", refreshed.refreshToken());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void accountWithoutMinecraftIsRejected() throws Exception {
        StubHttpClient client = new StubHttpClient(request -> {
            if (request.uri().equals(XSTS)) {
                return ok("{\"Token\":\"xsts\",\"DisplayClaims\":{\"xui\":[{\"uhs\":\"u\",\"xid\":\"42\"}]}}");
            }
            if (request.uri().equals(MC_PROFILE)) {
                return ok("{\"error\":\"NOT_FOUND\"}");
            }
            if (request.uri().equals(MC_LOGIN)) {
                return ok("{\"access_token\":\"mc\"}");
            }
            return ok("{\"Token\":\"xbl\",\"DisplayClaims\":{\"xui\":[{\"uhs\":\"u\"}]}}");
        });
        List<MicrosoftLoginProgress> progress = Collections.synchronizedList(new ArrayList<>());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<MicrosoftAccount> future = executor.submit(() ->
                MicrosoftAccount.login(client, "test-client", progress::add));
        try {
            MicrosoftLoginProgress browser = awaitStage(progress, MicrosoftLoginProgress.Stage.BROWSER_URL);
            String state = queryParam(browser.url().getQuery(), "state");
            URI redirectUri = URI.create(queryParam(browser.url().getQuery(), "redirect_uri"));
            HttpClient browserClient = HttpClient.newHttpClient();
            URI hit = URI.create("http://127.0.0.1:" + redirectUri.getPort() + "/?code=nope&state=" + state);
            browserClient.send(HttpRequest.newBuilder(hit).GET().build(), HttpResponse.BodyHandlers.ofString());

            ExecutionException failure = assertThrows(ExecutionException.class, () -> future.get(30, TimeUnit.SECONDS));
            assertTrue(failure.getCause() instanceof IOException);
            assertTrue(failure.getCause().getMessage().contains("does not own Minecraft"));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void saveAndLoadRoundTripPreservesAccount() throws Exception {
        MicrosoftAccount account = new MicrosoftAccount(http(), "test-client", "Player",
                "11111111-2222-3333-4444-555555555555", "mc-token", "refresh-token", "xuid-9");
        Path file = temp.resolve("accounts").resolve("player.json");
        account.save(file);
        assertTrue(Files.isRegularFile(file));

        MicrosoftAccount loaded = MicrosoftAccount.load(file);
        assertEquals(account.username(), loaded.username());
        assertEquals(account.uuid(), loaded.uuid());
        assertEquals(account.accessToken(), loaded.accessToken());
        assertEquals(account.refreshToken(), loaded.refreshToken());
        assertEquals(account.xuid(), loaded.xuid());
    }

    @Test
    void saveRestrictsAccountFileToOwnerOnPosixSystems() throws Exception {
        Assumptions.assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
        MicrosoftAccount account = new MicrosoftAccount(http(), "test-client", "Player",
                "11111111-2222-3333-4444-555555555555", "mc-token", "refresh-token", "xuid-9");
        Path file = temp.resolve("accounts").resolve("player.json");
        account.save(file);
        assertEquals(Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                Files.getPosixFilePermissions(file));
    }

    @Test
    void loadRejectsMissingAndCorruptFiles() throws Exception {
        Path missing = temp.resolve("missing.json");
        assertThrows(IOException.class, () -> MicrosoftAccount.load(missing));
        Path corrupt = temp.resolve("corrupt.json");
        Files.writeString(corrupt, "{not json");
        IOException failure = assertThrows(IOException.class, () -> MicrosoftAccount.load(corrupt));
        assertTrue(failure.getMessage().contains("Invalid Microsoft account file"));
    }

    @Test
    void loginRejectsNullArguments() {
        assertThrows(NullPointerException.class, () -> MicrosoftAccount.login(null, item -> {
        }));
        assertThrows(NullPointerException.class,
                () -> MicrosoftAccount.login("client-id", null));
        assertThrows(NullPointerException.class,
                () -> MicrosoftAccount.login(http(), null, item -> {
                }));
        assertThrows(NullPointerException.class,
                () -> MicrosoftAccount.login(null, null, item -> {
                }));
    }

    @Test
    void publicLoginDelegatesToDefaultClientAndReportsBrowserErrors() throws Exception {
        List<MicrosoftLoginProgress> progress = Collections.synchronizedList(new ArrayList<>());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<MicrosoftAccount> future = executor.submit(() ->
                MicrosoftAccount.login("test-client", progress::add));
        try {
            MicrosoftLoginProgress browser = awaitStage(progress, MicrosoftLoginProgress.Stage.BROWSER_URL);
            String state = queryParam(browser.url().getQuery(), "state");
            URI redirectUri = URI.create(queryParam(browser.url().getQuery(), "redirect_uri"));
            HttpClient browserClient = HttpClient.newHttpClient();
            URI hit = URI.create("http://127.0.0.1:" + redirectUri.getPort()
                    + "/?error=access_denied&error_description=user+aborted&state=" + state);
            browserClient.send(HttpRequest.newBuilder(hit).GET().build(), HttpResponse.BodyHandlers.ofString());

            ExecutionException failure = assertThrows(ExecutionException.class, () -> future.get(30, TimeUnit.SECONDS));
            Throwable root = failure.getCause();
            while (root.getCause() != null) {
                root = root.getCause();
            }
            assertTrue(root.getMessage().contains("access_denied"), root.getMessage());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void callbackServerRejectsBadRequestsAndSurvivesAbortedConnections() throws Exception {
        StubHttpClient client = new StubHttpClient(request -> ok("{\"access_token\":\"mc\"}"));
        List<MicrosoftLoginProgress> progress = Collections.synchronizedList(new ArrayList<>());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<MicrosoftAccount> future = executor.submit(() ->
                MicrosoftAccount.login(client, "test-client", progress::add));
        try {
            MicrosoftLoginProgress browser = awaitStage(progress, MicrosoftLoginProgress.Stage.BROWSER_URL);
            String state = queryParam(browser.url().getQuery(), "state");
            int port = URI.create(queryParam(browser.url().getQuery(), "redirect_uri")).getPort();

            // A request without a query: parseQuery(null) yields no params and the state does not match.
            HttpClient browserClient = HttpClient.newHttpClient();
            HttpResponse<String> empty = browserClient.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(400, empty.statusCode());
            assertTrue(empty.body().contains("Unknown authorization state"));

            // State matches, but no code and no error: the browser returned without a code.
            HttpResponse<String> noCode = browserClient.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/?state=" + state)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, noCode.statusCode());

            // Connections aborted before the response is written must not break the server.
            for (int attempt = 0; attempt < 10; attempt++) {
                try (var socket = new java.net.Socket("127.0.0.1", port)) {
                    socket.setSoLinger(true, 0);
                    var out = socket.getOutputStream();
                    out.write(("GET /?state=" + state + " HTTP/1.1\r\nHost: localhost\r\n\r\n")
                            .getBytes(StandardCharsets.UTF_8));
                    out.flush();
                } catch (java.io.IOException ignored) {
                    // The server may already have stopped once the login finished.
                }
                Thread.sleep(10);
            }

            ExecutionException failure = assertThrows(ExecutionException.class, () -> future.get(30, TimeUnit.SECONDS));
            Throwable root = failure.getCause();
            while (root.getCause() != null) {
                root = root.getCause();
            }
            assertTrue(root instanceof IOException, String.valueOf(root));
            assertTrue(root.getMessage().contains("returned no code"), root.getMessage());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void loginTimesOutWhenBrowserNeverResponds() throws Exception {
        StubHttpClient client = new StubHttpClient(request -> ok("{}"));
        long original = MicrosoftAccount.LOGIN_TIMEOUT_MILLIS;
        MicrosoftAccount.LOGIN_TIMEOUT_MILLIS = 200;
        List<MicrosoftLoginProgress> progress = Collections.synchronizedList(new ArrayList<>());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<MicrosoftAccount> future = executor.submit(() ->
                MicrosoftAccount.login(client, "test-client", progress::add));
        try {
            awaitStage(progress, MicrosoftLoginProgress.Stage.WAITING_FOR_AUTHORIZATION);
            ExecutionException failure = assertThrows(ExecutionException.class, () -> future.get(30, TimeUnit.SECONDS));
            assertTrue(failure.getCause() instanceof IOException);
            assertTrue(failure.getCause().getMessage().contains("Timed out waiting for Microsoft authorization"),
                    failure.getCause().getMessage());
        } finally {
            MicrosoftAccount.LOGIN_TIMEOUT_MILLIS = original;
            executor.shutdownNow();
        }
    }

    @Test
    void loginPropagatesInterruptionWhileWaitingForAuthorization() throws Exception {
        StubHttpClient client = new StubHttpClient(request -> ok("{}"));
        List<MicrosoftLoginProgress> progress = Collections.synchronizedList(new ArrayList<>());
        var failure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        Thread worker = new Thread(() -> {
            try {
                MicrosoftAccount.login(client, "test-client", progress::add);
            } catch (Throwable thrown) {
                failure.set(thrown);
            }
        });
        worker.start();
        try {
            awaitStage(progress, MicrosoftLoginProgress.Stage.WAITING_FOR_AUTHORIZATION);
            worker.interrupt();
            worker.join(5000);
            assertFalse(worker.isAlive(), "login thread should exit on interruption");
            assertInstanceOf(InterruptedException.class, failure.get());
        } finally {
            worker.interrupt();
            worker.join(5000);
        }
    }

    @Test
    void loadRejectsIncompleteAccountFiles() throws Exception {
        Path incomplete = temp.resolve("incomplete.json");
        Files.writeString(incomplete, "{\"username\":\"Player\"}");
        IOException failure = assertThrows(IOException.class, () -> MicrosoftAccount.load(incomplete));
        assertTrue(failure.getMessage().contains("Incomplete Microsoft account file"));
    }

    @Test
    void tokenExchangeReportsHttpErrorsFromMicrosoft() throws Exception {
        StubHttpClient client = new StubHttpClient(request ->
                request.uri().equals(MSA_TOKEN) ? StubHttpClient.Reply.status(500) : ok("{}"));
        List<MicrosoftLoginProgress> progress = Collections.synchronizedList(new ArrayList<>());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<MicrosoftAccount> future = executor.submit(() ->
                MicrosoftAccount.login(client, "test-client", progress::add));
        try {
            MicrosoftLoginProgress browser = awaitStage(progress, MicrosoftLoginProgress.Stage.BROWSER_URL);
            String state = queryParam(browser.url().getQuery(), "state");
            URI redirectUri = URI.create(queryParam(browser.url().getQuery(), "redirect_uri"));
            HttpClient browserClient = HttpClient.newHttpClient();
            URI hit = URI.create("http://127.0.0.1:" + redirectUri.getPort() + "/?code=abc&state=" + state);
            browserClient.send(HttpRequest.newBuilder(hit).GET().build(), HttpResponse.BodyHandlers.ofString());

            ExecutionException failure = assertThrows(ExecutionException.class, () -> future.get(30, TimeUnit.SECONDS));
            assertTrue(failure.getCause() instanceof IOException);
            assertTrue(failure.getCause().getMessage().contains("failed with HTTP 500"),
                    failure.getCause().getMessage());
        } finally {
            executor.shutdownNow();
        }
    }

    // --- helpers ---

    @Test
    void profileFetchReportsHttpErrors() throws Exception {
        StubHttpClient client = new StubHttpClient(request -> {
            if (request.uri().equals(MSA_TOKEN)) {
                return ok("{\"access_token\":\"msa\",\"refresh_token\":\"refresh\"}");
            }
            if (request.uri().equals(XBL)) {
                return ok("{\"Token\":\"xbl\",\"DisplayClaims\":{\"xui\":[{\"uhs\":\"uhs\"}]}}");
            }
            if (request.uri().equals(XSTS)) {
                return ok("{\"Token\":\"xsts\",\"DisplayClaims\":{\"xui\":[{\"uhs\":\"uhs\",\"xid\":\"42\"}]}}");
            }
            if (request.uri().equals(MC_LOGIN)) {
                return ok("{\"access_token\":\"mc\"}");
            }
            if (request.uri().equals(MC_PROFILE)) {
                return StubHttpClient.Reply.status(500);
            }
            return StubHttpClient.Reply.status(404);
        });
        List<MicrosoftLoginProgress> progress = Collections.synchronizedList(new ArrayList<>());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<MicrosoftAccount> future = executor.submit(() ->
                MicrosoftAccount.login(client, "test-client", progress::add));
        try {
            MicrosoftLoginProgress browser = awaitStage(progress, MicrosoftLoginProgress.Stage.BROWSER_URL);
            String state = queryParam(browser.url().getQuery(), "state");
            URI redirectUri = URI.create(queryParam(browser.url().getQuery(), "redirect_uri"));
            HttpClient browserClient = HttpClient.newHttpClient();
            URI hit = URI.create("http://127.0.0.1:" + redirectUri.getPort() + "/?code=abc&state=" + state);
            browserClient.send(HttpRequest.newBuilder(hit).GET().build(), HttpResponse.BodyHandlers.ofString());

            ExecutionException failure = assertThrows(ExecutionException.class, () -> future.get(30, TimeUnit.SECONDS));
            assertTrue(failure.getCause() instanceof IOException);
            assertTrue(failure.getCause().getMessage().contains("failed with HTTP 500"),
                    failure.getCause().getMessage());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void readTokensReportsErrorResponse() throws Exception {
        StubHttpClient client = new StubHttpClient(request ->
                request.uri().equals(MSA_TOKEN)
                        ? ok("{\"error\":\"invalid_grant\",\"error_description\":\"bad code\"}")
                        : ok("{}"));
        List<MicrosoftLoginProgress> progress = Collections.synchronizedList(new ArrayList<>());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<MicrosoftAccount> future = executor.submit(() ->
                MicrosoftAccount.login(client, "test-client", progress::add));
        try {
            MicrosoftLoginProgress browser = awaitStage(progress, MicrosoftLoginProgress.Stage.BROWSER_URL);
            String state = queryParam(browser.url().getQuery(), "state");
            URI redirectUri = URI.create(queryParam(browser.url().getQuery(), "redirect_uri"));
            HttpClient browserClient = HttpClient.newHttpClient();
            URI hit = URI.create("http://127.0.0.1:" + redirectUri.getPort() + "/?code=abc&state=" + state);
            browserClient.send(HttpRequest.newBuilder(hit).GET().build(), HttpResponse.BodyHandlers.ofString());

            ExecutionException failure = assertThrows(ExecutionException.class, () -> future.get(30, TimeUnit.SECONDS));
            assertTrue(failure.getCause() instanceof IOException);
            assertTrue(failure.getCause().getMessage().contains("invalid_grant"),
                    failure.getCause().getMessage());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void readTokensRejectsInvalidJson() throws Exception {
        StubHttpClient client = new StubHttpClient(request ->
                request.uri().equals(MSA_TOKEN) ? ok("not json") : ok("{}"));
        List<MicrosoftLoginProgress> progress = Collections.synchronizedList(new ArrayList<>());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<MicrosoftAccount> future = executor.submit(() ->
                MicrosoftAccount.login(client, "test-client", progress::add));
        try {
            MicrosoftLoginProgress browser = awaitStage(progress, MicrosoftLoginProgress.Stage.BROWSER_URL);
            String state = queryParam(browser.url().getQuery(), "state");
            URI redirectUri = URI.create(queryParam(browser.url().getQuery(), "redirect_uri"));
            HttpClient browserClient = HttpClient.newHttpClient();
            URI hit = URI.create("http://127.0.0.1:" + redirectUri.getPort() + "/?code=abc&state=" + state);
            browserClient.send(HttpRequest.newBuilder(hit).GET().build(), HttpResponse.BodyHandlers.ofString());

            ExecutionException failure = assertThrows(ExecutionException.class, () -> future.get(30, TimeUnit.SECONDS));
            assertTrue(failure.getCause() instanceof IOException);
            assertTrue(failure.getCause().getMessage().contains("Invalid Microsoft response"),
                    failure.getCause().getMessage());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void loginFailsWhenSha256IsUnavailable() throws Exception {
        java.security.Provider[] providers = java.security.Security.getProviders();
        try {
            for (java.security.Provider provider : providers) {
                java.security.Security.removeProvider(provider.getName());
            }
            MicrosoftAccount.httpClient(); // ensure the class is initialized before providers disappear
            StubHttpClient client = new StubHttpClient(request -> ok("{}"));
            IOException failure = assertThrows(IOException.class,
                    () -> MicrosoftAccount.login(client, "test-client", item -> {
                    }));
            assertTrue(failure.getMessage().contains("SHA-256 is unavailable"), failure.getMessage());
        } finally {
            for (int i = 0; i < providers.length; i++) {
                java.security.Security.insertProviderAt(providers[i], i + 1);
            }
        }
    }

    @Test
    void constructorRejectsMissingFieldsAndAcceptsNullXuid() {
        assertThrows(IllegalStateException.class,
                () -> new MicrosoftAccount(http(), "client", null, "uuid", "token", "refresh", null));
        assertThrows(IllegalStateException.class,
                () -> new MicrosoftAccount(http(), "client", "Player", null, "token", "refresh", null));
        assertThrows(IllegalStateException.class,
                () -> new MicrosoftAccount(http(), "client", "Player", "uuid", null, "refresh", null));
        assertEquals("", new MicrosoftAccount(http(), "client", "Player", "uuid", "token", "refresh", null).xuid());
    }
}

