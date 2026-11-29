package dev.opencollab.paletter.tools.acquire;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The GET requests of the tooling (BDS links and zips, GitHub, the wiki): the JDK's {@link HttpClient} with a timeout per
 * request, a few tries with doubling backoff (a short {@code Retry-After} of a 429 or 503 replaces the backoff), and a user
 * agent that names the project and no person. A request every try failed, or that was answered with a status a retry does
 * not change, throws {@link NetworkException}; a download whose check fails throws the check's exception.
 *
 * @param tries how many times a request is tried
 * @param backoff the wait before the second try; it doubles for each try after that
 * @param timeout how long one try may take, the body included
 * @param retryAfterLimit the longest {@code Retry-After} that is honoured
 * @param sleeper how a wait between tries is spent (the tests count the waits instead)
 */
public record Http(int tries, Duration backoff, Duration timeout, Duration retryAfterLimit, Sleeper sleeper) {
    public static final String PROJECT_URL = "https://github.com/opencollab-incubator/Paletter";
    public static final String USER_AGENT = "Paletter-tools (+" + PROJECT_URL + ")";
    public static final Http DEFAULT = new Http(3, Duration.ofSeconds(2), Duration.ofMinutes(15));
    /** minecraft.net refuses bursts: fewer tries, a minute apart. */
    public static final Http MINECRAFT = new Http(2, Duration.ofSeconds(60), Duration.ofMinutes(15));

    private static final HttpClient CLIENT = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(30))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build();

    @FunctionalInterface
    public interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    @FunctionalInterface
    public interface Check {
        void check(Path file) throws IOException;
    }

    /** A request the network failed, with the HTTP status of the last answer (0 if there was none). */
    public static final class NetworkException extends IOException {
        private final int status;

        NetworkException(String message, int status, Throwable cause) {
            super(message, cause);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    public Http(int tries, Duration backoff, Duration timeout) {
        this(tries, backoff, timeout, Duration.ofMinutes(5), Thread::sleep);
    }

    public String get(String url) throws IOException, InterruptedException {
        return get(url, Map.of());
    }

    public String get(String url, Map<String, String> headers) throws IOException, InterruptedException {
        return send(url, headers, BodyHandlers.ofString());
    }

    /** Downloads into {@code file}, which is written only once the body arrived whole and passed {@code check}. */
    public void download(String url, Path file, Map<String, String> headers, Check check) throws IOException, InterruptedException {
        Path part = file.resolveSibling(file.getFileName() + ".part");
        try {
            send(url, headers, BodyHandlers.ofFile(part));
            check.check(part);
            Files.move(part, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(part);
        }
    }

    private <T> T send(String url, Map<String, String> headers, BodyHandler<T> handler) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).timeout(timeout).header("User-Agent", USER_AGENT);
        headers.forEach(request::setHeader);
        IOException last = null;
        int status = 0;
        for (int attempt = 1; attempt <= tries; attempt++) {
            long wait = backoff.toMillis() << (attempt - 1);
            try {
                HttpResponse<T> response = answer(request.build(), handler);
                if (response.statusCode() == 200) {
                    return response.body();
                }
                status = response.statusCode();
                last = new IOException("HTTP " + status);
                if (!retried(status)) {
                    break;
                }
                if (status == 429 || status == 503) {
                    long retryAfter = retryAfter(response.headers().firstValue("Retry-After").orElse(null), retryAfterLimit);
                    wait = retryAfter >= 0 ? retryAfter : wait;
                }
            } catch (IOException e) {
                status = 0;
                last = e;
            }
            if (attempt < tries) {
                System.out.println("GET " + url + " failed (" + last.getMessage() + "), try " + (attempt + 1) + " of " + tries
                    + " in " + Duration.ofMillis(wait).toSeconds() + " s");
                sleeper.sleep(wait);
            }
        }
        throw new NetworkException("GET " + url + " failed: " + last.getMessage(), status, last);
    }

    /** The response, body included, within {@link #timeout} (the client's own timeout ends at the headers). */
    private <T> HttpResponse<T> answer(HttpRequest request, BodyHandler<T> handler) throws IOException, InterruptedException {
        CompletableFuture<HttpResponse<T>> future = CLIENT.sendAsync(request, handler);
        try {
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new HttpTimeoutException("no whole answer within " + timeout);
        } catch (ExecutionException e) {
            throw e.getCause() instanceof IOException io ? io : new IOException(e.getCause());
        }
    }

    public static boolean retried(int status) {
        return status >= 500 || status == 408 || status == 429;
    }

    static long retryAfter(String header, Duration limit) {
        if (header == null || !header.strip().matches("[0-9]{1,9}")) {
            return -1;
        }
        long seconds = Long.parseLong(header.strip());
        return seconds <= limit.toSeconds() ? seconds * 1000 : -1;
    }
}
