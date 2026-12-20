package io.github.kotykua.litemc;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;

final class ArtifactStore {
    private static final int DOWNLOAD_ATTEMPTS = 3;
    private static final Set<String> LITELOADER_HOSTS =
            Set.of("dl.liteloader.com", "redirector.liteloader.com", "repo.mumfrey.com");
    private final HttpClient http;

    ArtifactStore(HttpClient http) {
        this.http = http;
    }

    String readText(URI uri) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20)).build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new HttpFailure(uri, response.statusCode());
        }
        requireSecureResponseChain(response);
        return response.body();
    }

    /** Returns true when a missing or corrupted artifact was downloaded. */
    boolean ensure(Download download) throws IOException, InterruptedException {
        Path target = download.target();
        if (matches(target, download)) {
            return false;
        }
        fetch(download, (file, response) -> {});
        return true;
    }

    void fetch(Download download, DownloadVerification verification) throws IOException, InterruptedException {
        Path target = download.target();
        Files.createDirectories(target.getParent());
        var request = HttpRequest.newBuilder(download.uri()).timeout(Duration.ofMinutes(2)).build();
        for (int attempt = 1; ; attempt++) {
            Path temp = Files.createTempFile(target.getParent(), "litemc-", ".part");
            try {
                var response = http.send(request, info -> info.statusCode() == 200
                        ? HttpResponse.BodySubscribers.ofFile(temp)
                        : HttpResponse.BodySubscribers.replacing(temp));
                if (response.statusCode() != 200) {
                    throw new HttpFailure(download.uri(), response.statusCode());
                }
                requireSecureResponseChain(response);
                if (!matches(temp, download)) {
                    throw new IOException("Checksum or size mismatch for " + download.uri());
                }
                verification.verify(temp, response);
                replace(temp, target);
                return;
            } catch (IOException exception) {
                if (attempt == DOWNLOAD_ATTEMPTS
                        || (exception instanceof HttpFailure failure && !failure.isRetryable())) {
                    throw new IOException("Could not download " + target, exception);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
            Thread.sleep(250L * attempt);
        }
    }

    static void mirror(Download download, Path target) throws IOException {
        if (matches(target, download)) {
            return;
        }
        copy(download.target(), target);
    }

    static void copy(Path source, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(target.getParent(), "litemc-", ".part");
        try {
            Files.copy(source, temp, StandardCopyOption.REPLACE_EXISTING);
            replace(temp, target);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static void writeText(Path target, String contents) throws IOException {
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(target.getParent(), "litemc-", ".part");
        try {
            Files.writeString(temp, contents);
            replace(temp, target);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void replace(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static boolean matches(Path file, Download download) throws IOException {
        if (!Files.isRegularFile(file) || (download.size() != null && Files.size(file) != download.size())) {
            return false;
        }
        if (download.checksum() == null) {
            return Files.size(file) > 0;
        }
        return hash(file, algorithm(download.checksum())).equals(download.checksum());
    }

    private static String algorithm(String checksum) throws IOException {
        return switch (checksum.length()) {
            case 32 -> "MD5";
            case 40 -> "SHA-1";
            case 64 -> "SHA-256";
            default -> throw new IOException("Unsupported checksum length: " + checksum.length());
        };
    }

    static String hash(Path file, String algorithm) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
        try (InputStream input = Files.newInputStream(file)) {
            byte[] buffer = new byte[32 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) {
                digest.update(buffer, 0, count);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    static Path resolve(Path root, String name) throws IOException {
        if (name == null || name.contains("\\") || name.contains(":") || name.indexOf(0) >= 0) {
            throw new IOException("Invalid Minecraft file path: " + name);
        }
        for (String segment : name.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new IOException("Invalid Minecraft file path: " + name);
            }
        }
        return root.resolve(name);
    }

    static Download download(Path target, String url, String sha1, Long size) throws IOException {
        if (sha1 == null || !sha1.matches("[0-9a-fA-F]{40}")) {
            throw new IOException("Invalid download checksum or size for " + target);
        }
        return artifact(target, url, sha1, size);
    }

    static Download artifact(Path target, String url, String checksum, Long size) throws IOException {
        if ((checksum != null && !checksum.matches("[0-9a-fA-F]{32}|[0-9a-fA-F]{40}|[0-9a-fA-F]{64}")) || (size != null && size < 0)) {
            throw new IOException("Invalid download checksum or size for " + target);
        }
        URI uri;
        try {
            uri = URI.create(Metadata.required(url, "download URL"));
            boolean https = "https".equalsIgnoreCase(uri.getScheme());
            boolean loopback = "http".equalsIgnoreCase(uri.getScheme()) && "127.0.0.1".equals(uri.getHost());
            if (uri.getHost() == null || (!https && !loopback)) {
                throw new IllegalArgumentException("Expected an HTTPS URL");
            }
        } catch (IllegalArgumentException exception) {
            throw new IOException("Invalid download URL for " + target, exception);
        }
        return new Download(target, uri, checksum == null ? null : checksum.toLowerCase(Locale.ROOT), size);
    }

    boolean ensureMaven(Download artifact) throws IOException, InterruptedException {
        if (artifact.checksum() != null) {
            return ensure(artifact);
        }
        Path checksum = artifact.target().resolveSibling(artifact.target().getFileName() + ".litemc.sha1");
        if (Files.isRegularFile(checksum)) {
            return ensure(download(artifact.target(), artifact.uri().toString(), Files.readString(checksum), artifact.size()));
        }
        if (matches(artifact.target(), artifact)) {
            return false;
        }
        try {
            String sidecar = readText(URI.create(artifact.uri() + ".sha1")).strip();
            String sha1 = sidecar.split("\\s+", 2)[0];
            boolean downloaded = ensure(download(artifact.target(), artifact.uri().toString(), sha1, artifact.size()));
            writeText(checksum, sha1);
            return downloaded;
        } catch (HttpFailure failure) {
            if (failure.status == 404) {
                throw new IOException("No trusted SHA-1 checksum is available for " + artifact.uri(), failure);
            }
            throw failure;
        }
    }

    private static void requireSecureResponseChain(HttpResponse<?> response) throws IOException {
        for (var stage = response; stage != null; stage = stage.previousResponse().orElse(null)) {
            URI uri = stage.uri();
            boolean https = "https".equalsIgnoreCase(uri.getScheme());
            boolean loopback = "http".equalsIgnoreCase(uri.getScheme()) && "127.0.0.1".equals(uri.getHost());
            if (!https && !loopback) {
                throw new IOException("Insecure download redirect rejected: " + uri);
            }
        }
    }

    void ensureLiteLoader(Download artifact) throws IOException, InterruptedException {
        if (matches(artifact.target(), artifact)) {
            return;
        }
        URI uri = artifact.uri();
        // Old download endpoints send HTTP redirects even though the targets serve HTTPS.
        for (int redirect = 0; redirect < 5; redirect++) {
            var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20))
                    .method("HEAD", HttpRequest.BodyPublishers.noBody()).build();
            var response = http.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() == 200) {
                ensure(new Download(artifact.target(), uri, artifact.checksum(), artifact.size()));
                return;
            }
            String location = response.headers().firstValue("Location").orElse(null);
            if (response.statusCode() < 300 || response.statusCode() >= 400 || location == null) {
                throw new HttpFailure(uri, response.statusCode());
            }
            URI target = uri.resolve(location);
            if (target.getHost() == null || !LITELOADER_HOSTS.contains(target.getHost()) || target.getUserInfo() != null) {
                throw new IOException("Unexpected LiteLoader download host: " + target);
            }
            String query = target.getRawQuery() == null ? "" : "?" + target.getRawQuery();
            uri = URI.create("https://" + target.getHost() + target.getRawPath() + query);
        }
        throw new IOException("Too many LiteLoader download redirects: " + artifact.uri());
    }

    record Download(Path target, URI uri, String checksum, Long size) {}

    @FunctionalInterface
    interface DownloadVerification {
        void verify(Path file, HttpResponse<Path> response) throws IOException;
    }

    private static final class HttpFailure extends IOException {
        private final int status;

        HttpFailure(URI uri, int status) {
            super("HTTP " + status + " from " + uri);
            this.status = status;
        }

        boolean isRetryable() {
            return status == 408 || status == 429 || status >= 500;
        }
    }
}
