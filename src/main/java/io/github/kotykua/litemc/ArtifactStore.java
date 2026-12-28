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
import java.util.Map;
import java.util.Set;

/**
 * Downloads and verifies game artifacts. All downloads must come from HTTPS
 * (or loopback HTTP), every redirect in the chain is checked, and files are
 * verified by checksum and size before being moved into place atomically.
 */
final class ArtifactStore {
    /**
     * How many times a failed download is retried before giving up.
     */
    private static final int DOWNLOAD_ATTEMPTS = 3;
    /**
     * Hosts that LiteLoader downloads may redirect to.
     */
    private static final Set<String> LITELOADER_HOSTS =
            Set.of("dl.liteloader.com", "redirector.liteloader.com", "repo.mumfrey.com");
    /**
     * the HTTP client used for downloads.
     */
    private final HttpClient http;

    /**
     * Creates an artifact store that uses the given HTTP client.
     *
     * @param http the HTTP client
     */
    ArtifactStore(HttpClient http) {
        this.http = http;
    }

    /**
     * Copies a downloaded file to the target unless the target already
     * matches the download (same checksum and size).
     *
     * @param download the verified source file
     * @param target   the destination
     * @throws IOException if the copy fails
     */
    static void mirror(Download download, Path target) throws IOException {
        if (matches(target, download)) {
            return;
        }
        copy(download.target(), target);
    }

    /**
     * Copies a file to the target, atomically replacing any existing file.
     *
     * @param source the source file
     * @param target the destination
     * @throws IOException if the copy fails
     */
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

    /**
     * Writes text to the target, atomically replacing any existing file.
     *
     * @param target   the destination
     * @param contents the text to write
     * @throws IOException if the write fails
     */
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

    /**
     * Moves the temporary file onto the target, atomically if possible.
     *
     * @param temp   the temporary file
     * @param target the destination
     * @throws IOException if the move fails
     */
    private static void replace(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Checks whether a local file matches a download: it must be a regular
     * file with the expected size and checksum (or, without a checksum, non-empty).
     *
     * @param file     the local file to check
     * @param download the expected download
     * @return whether the file matches
     * @throws IOException if the file cannot be read
     */
    static boolean matches(Path file, Download download) throws IOException {
        if (!Files.isRegularFile(file) || (download.size() != null && Files.size(file) != download.size())) {
            return false;
        }
        if (download.checksum() == null) {
            return Files.size(file) > 0;
        }
        return hash(file, algorithm(download.checksum())).equals(download.checksum());
    }

    /**
     * Maps a checksum string to the hash algorithm that produces it,
     * based on its length.
     *
     * @param checksum the hex checksum
     * @return the algorithm name (MD5, SHA-1, SHA-256, or SHA-512)
     * @throws IOException if the checksum length is not 32, 40, 64, or 128
     */
    private static String algorithm(String checksum) throws IOException {
        return switch (checksum.length()) {
            case 32 -> "MD5";
            case 40 -> "SHA-1";
            case 64 -> "SHA-256";
            case 128 -> "SHA-512";
            default -> throw new IOException("Unsupported checksum length: " + checksum.length());
        };
    }

    /**
     * Hashes a file with the given algorithm.
     *
     * @param file      the file to hash
     * @param algorithm the hash algorithm name
     * @return the lowercase hex digest
     * @throws IOException if the file cannot be read
     */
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

    /**
     * Resolves a path from Minecraft metadata against a root directory,
     * rejecting absolute paths, empty segments, and parent traversal.
     *
     * @param root the root directory
     * @param name the relative path from metadata
     * @return the resolved path, guaranteed to stay under the root
     * @throws IOException if the path is invalid
     */
    static Path resolve(Path root, String name) throws IOException {
        requirePath(name);
        return root.resolve(name);
    }

    /**
     * Validates a relative path from metadata: it must not be null or
     * contain backslashes, colons, or absolute prefixes; it must also
     * reject empty segments and current/parent directory segments.
     *
     * @param name the relative path from metadata
     * @throws IOException if the path is invalid
     */
    static void requirePath(String name) throws IOException {
        if (name == null || name.contains("\\") || name.contains(":") || name.indexOf(0) >= 0) {
            throw new IOException("Invalid Minecraft file path: " + name);
        }
        for (String segment : name.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new IOException("Invalid Minecraft file path: " + name);
            }
        }
    }

    /**
     * Describes a download with a required checksum: SHA-1, SHA-256, or
     * SHA-512.
     *
     * @param target   where the file is stored
     * @param url      the download URL (HTTPS or loopback HTTP)
     * @param checksum the required checksum
     * @param size     the expected size, or null
     * @return the download description
     * @throws IOException if the URL, checksum, or size is invalid
     */
    static Download download(Path target, String url, String checksum, Long size) throws IOException {
        if (checksum == null || !(checksum.matches("[0-9a-fA-F]{40}")
                || checksum.matches("[0-9a-fA-F]{64}") || checksum.matches("[0-9a-fA-F]{128}"))) {
            throw new IOException("Invalid download checksum or size for " + target);
        }
        return artifact(target, url, checksum, size);
    }

    /**
     * Describes a download with an optional MD5, SHA-1, SHA-256, or SHA-512
     * checksum.
     *
     * @param target   where the file is stored
     * @param url      the download URL (HTTPS or loopback HTTP)
     * @param checksum the checksum, or null if none is known
     * @param size     the expected size, or null
     * @return the download description
     * @throws IOException if the URL, checksum, or size is invalid
     */
    static Download artifact(Path target, String url, String checksum, Long size) throws IOException {
        if ((checksum != null && !checksum.matches("[0-9a-fA-F]{32}|[0-9a-fA-F]{40}|[0-9a-fA-F]{64}|[0-9a-fA-F]{128}")) || (size != null && size < 0)) {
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

    /**
     * Rejects a response whose chain of redirects (including intermediate
     * responses) left the HTTPS (or loopback) requirement behind.
     *
     * @param response the final response
     * @throws IOException if any stage of the chain was insecure
     */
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

    /**
     * Downloads a small text document (e.g. JSON metadata) and returns it.
     *
     * @param uri the document URL
     * @return the response body
     * @throws IOException if the request fails or returns a non-200 status
     */
    String readText(URI uri) throws IOException, InterruptedException {
        return readText(uri, Map.of());
    }

    /**
     * Downloads a small text document, sending the given headers with the
     * request, and returns it.
     *
     * @param uri     the document URL
     * @param headers the request headers
     * @return the response body
     * @throws IOException if the request fails or returns a non-200 status
     */
    String readText(URI uri, Map<String, String> headers) throws IOException, InterruptedException {
        var builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20));
        headers.forEach(builder::header);
        var response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new HttpFailure(uri, response.statusCode());
        }
        requireSecureResponseChain(response);
        return response.body();
    }

    /**
     * Ensures the download's target file exists and matches, downloading it if needed.
     *
     * @param download the download to ensure
     * @return whether the file was downloaded (false if it was already present)
     * @throws IOException if the download fails
     */
    boolean ensure(Download download) throws IOException, InterruptedException {
        return ensure(download, Map.of());
    }

    /**
     * Ensures the download's target file exists and matches, downloading it
     * with the given request headers if needed.
     *
     * @param download the download to ensure
     * @param headers  the request headers
     * @return whether the file was downloaded (false if it was already present)
     * @throws IOException if the download fails
     */
    boolean ensure(Download download, Map<String, String> headers) throws IOException, InterruptedException {
        Path target = download.target();
        if (matches(target, download)) {
            return false;
        }
        fetch(download, headers, (file, response) -> {
        });
        return true;
    }

    /**
     * Downloads a file, verifying its checksum and size and retrying transient
     * failures, then moves it atomically onto the target.
     *
     * @param download     the download to fetch
     * @param verification an extra check run on the downloaded file before it is moved
     * @throws IOException if the download fails after all attempts
     */
    void fetch(Download download, DownloadVerification verification) throws IOException, InterruptedException {
        fetch(download, Map.of(), verification);
    }

    /**
     * Downloads a file, sending the given request headers, verifying its
     * checksum and size and retrying transient failures, then moves it
     * atomically onto the target.
     *
     * @param download     the download to fetch
     * @param headers      the request headers
     * @param verification an extra check run on the downloaded file before it is moved
     * @throws IOException if the download fails after all attempts
     */
    void fetch(Download download, Map<String, String> headers, DownloadVerification verification)
            throws IOException, InterruptedException {
        Path target = download.target();
        Files.createDirectories(target.getParent());
        var builder = HttpRequest.newBuilder(download.uri()).timeout(Duration.ofMinutes(2));
        headers.forEach(builder::header);
        var request = builder.build();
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
            // Bounded retry backoff: sleeps only between download attempts,
            // at most DOWNLOAD_ATTEMPTS times, never polling a condition.
            //noinspection BusyWait
            Thread.sleep(250L * attempt);
        }
    }

    /**
     * Ensures a Maven artifact is present, trusting only SHA-1 checksums.
     * When the metadata has none, the checksum is taken from the repository's
     * {@code .sha1} sidecar file and cached next to the artifact.
     *
     * @param artifact the Maven artifact download
     * @return whether the artifact was downloaded
     * @throws IOException if no trusted checksum is available or the download fails
     */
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

    /**
     * Ensures a LiteLoader artifact is present. Follows up to five redirects
     * manually, but only to known LiteLoader hosts, and rewrites every hop to HTTPS.
     *
     * @param artifact the LiteLoader artifact download
     * @throws IOException if the download fails or redirects to an unexpected host
     */
    void ensureLiteLoader(Download artifact) throws IOException, InterruptedException {
        if (matches(artifact.target(), artifact)) {
            return;
        }
        URI uri = artifact.uri();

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

    /**
     * An extra verification step run on a downloaded file before it is moved into place.
     */
    @FunctionalInterface
    interface DownloadVerification {
        /**
         * Verifies a downloaded file.
         *
         * @param file     the downloaded temporary file
         * @param response the HTTP response that produced the file
         * @throws IOException if the file is not acceptable
         */
        void verify(Path file, HttpResponse<Path> response) throws IOException;
    }

    /**
     * A file to download: where it is stored, where it comes from, and how to verify it.
     *
     * @param target   where the file is stored
     * @param uri      the download URL
     * @param checksum the expected checksum (MD5, SHA-1, or SHA-256), or null
     * @param size     the expected size in bytes, or null
     */
    record Download(Path target, URI uri, String checksum, Long size) {
    }

    /**
     * An HTTP failure with its status code, used to decide whether a retry makes sense.
     */
    private static final class HttpFailure extends IOException {
        /**
         * the HTTP status code of the failed response.
         */
        private final int status;

        /**
         * Creates the failure.
         *
         * @param uri    the failed request URI
         * @param status the HTTP status code
         */
        HttpFailure(URI uri, int status) {
            super("HTTP " + status + " from " + uri);
            this.status = status;
        }

        /**
         * Whether the request is worth retrying: timeouts, rate limits, and server errors.
         *
         * @return true if the status indicates a transient failure
         */
        boolean isRetryable() {
            return status == 408 || status == 429 || status >= 500;
        }
    }
}
