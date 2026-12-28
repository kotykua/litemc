package io.github.kotykua.litemc;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpResponse.PushPromiseHandler;
import java.net.http.HttpResponse.ResponseInfo;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow;
import java.util.function.Function;

/**
 * Deterministic in-process HttpClient double used to reach redirect/timeout/error branches offline.
 */
final class StubHttpClient extends HttpClient {
    private final Function<HttpRequest, Reply> responder;

    StubHttpClient(Function<HttpRequest, Reply> responder) {
        this.responder = responder;
    }

    private static <T> HttpResponse<T> response(HttpRequest request, Reply reply, BodyHandler<T> handler) {
        HttpHeaders headers = HttpHeaders.of(reply.headers(), (name, value) -> true);
        Version protocol = Version.HTTP_1_1;
        ResponseInfo info = new ResponseInfo() {
            @Override
            public int statusCode() {
                return reply.status();
            }

            @Override
            public HttpHeaders headers() {
                return headers;
            }

            @Override
            public Version version() {
                return protocol;
            }
        };
        BodySubscriber<T> subscriber = handler.apply(info);
        subscriber.onSubscribe(new Flow.Subscription() {
            @Override
            public void request(long n) {
            }

            @Override
            public void cancel() {
            }
        });
        if (reply.body().length > 0) {
            subscriber.onNext(List.of(ByteBuffer.wrap(reply.body())));
        }
        subscriber.onComplete();
        T body;
        try {
            body = subscriber.getBody().toCompletableFuture().get();
        } catch (Exception failure) {
            throw new IllegalStateException("Stub body subscriber failed", failure);
        }
        return new HttpResponse<>() {
            @Override
            public int statusCode() {
                return reply.status();
            }

            @Override
            public HttpRequest request() {
                return request;
            }

            @Override
            @SuppressWarnings("unchecked")
            public Optional<HttpResponse<T>> previousResponse() {
                return Optional.ofNullable((HttpResponse<T>) reply.previous());
            }

            @Override
            public HttpHeaders headers() {
                return headers;
            }

            @Override
            public T body() {
                return body;
            }

            @Override
            public Optional<SSLSession> sslSession() {
                return Optional.empty();
            }

            @Override
            public URI uri() {
                return request.uri();
            }

            @Override
            public Version version() {
                return protocol;
            }
        };
    }

    @Override
    public <T> HttpResponse<T> send(HttpRequest request, BodyHandler<T> responseBodyHandler)
            throws IOException, InterruptedException {
        Reply reply = responder.apply(request);
        if (reply.error() != null) {
            if (reply.error() instanceof IOException failure) throw failure;
            if (reply.error() instanceof InterruptedException interrupted) throw interrupted;
            if (reply.error() instanceof RuntimeException runtime) throw runtime;
            throw new IOException(reply.error());
        }
        return response(request, reply, responseBodyHandler);
    }

    @Override
    public Optional<CookieHandler> cookieHandler() {
        return Optional.empty();
    }

    @Override
    public Optional<Duration> connectTimeout() {
        return Optional.empty();
    }

    @Override
    public Redirect followRedirects() {
        return Redirect.NEVER;
    }

    @Override
    public Optional<ProxySelector> proxy() {
        return Optional.empty();
    }

    @Override
    public SSLContext sslContext() {
        try {
            return SSLContext.getDefault();
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    @Override
    public SSLParameters sslParameters() {
        return new SSLParameters();
    }

    @Override
    public Optional<Authenticator> authenticator() {
        return Optional.empty();
    }

    @Override
    public Version version() {
        return Version.HTTP_1_1;
    }

    @Override
    public Optional<Executor> executor() {
        return Optional.empty();
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, BodyHandler<T> responseBodyHandler) {
        try {
            return CompletableFuture.completedFuture(send(request, responseBodyHandler));
        } catch (Exception failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, BodyHandler<T> responseBodyHandler,
                                                            PushPromiseHandler<T> pushPromiseHandler) {
        return sendAsync(request, responseBodyHandler);
    }

    record Reply(int status, Map<String, List<String>> headers, byte[] body, HttpResponse<?> previous,
                 Exception error) {
        static Reply status(int status) {
            return new Reply(status, Map.of(), new byte[0], null, null);
        }

        static Reply ok(byte[] body) {
            return new Reply(200, Map.of(), body, null, null);
        }

        static Reply redirect(int status, String location) {
            return new Reply(status, Map.of("Location", List.of(location)), new byte[0], null, null);
        }

        static Reply failure(Exception error) {
            return new Reply(0, Map.of(), new byte[0], null, error);
        }
    }
}
