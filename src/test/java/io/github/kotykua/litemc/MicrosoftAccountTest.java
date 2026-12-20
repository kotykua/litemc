package io.github.kotykua.litemc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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
        assertThrows(NullPointerException.class, () -> MicrosoftAccount.login(null, item -> {}));
        assertThrows(NullPointerException.class,
                () -> MicrosoftAccount.login("client-id", null));
        assertThrows(NullPointerException.class,
                () -> MicrosoftAccount.login(http(), null, item -> {}));
        assertThrows(NullPointerException.class,
                () -> MicrosoftAccount.login(null, null, item -> {}));
    }

    // --- helpers ---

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
}

