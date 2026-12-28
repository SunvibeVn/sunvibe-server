package vn.sunvibe.integration;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import vn.sunvibe.shared.time.AppClock;

/**
 * The web app's stored listing pages, as the API reaches them (listing-detail E07-S4 spec 4.3, E07S4-D4; ADR-012 decision
 * 6): the signed call that drops the pages of some tags, and the status a page answers. It knows HTTP and nothing of
 * listings, and is either off or bound to one web app; {@code ListingPageSignalConfig} decides which at start-up.
 *
 * <p>Both requests go to the configured origin alone: HTTP/1.1, a redirect never followed, the answer's body never read, a
 * fixed {@code User-Agent}, no cookie and no service key. An interrupt ends a call, stays set and throws. A log line is a
 * fixed code with the HTTP status, 0 when no answer came; neither it nor an exception holds the key, the signature, a
 * listing's code, an address or a body, so no exception of the client is kept as a cause.
 */
public class WebListingPagesAdapter {

    /** No HTTP answer: no connection, or none in time. */
    private static final int NO_ANSWER = 0;

    private static final int DROPPED = 204;
    private static final int MAX_TAGS = 4;
    private static final Pattern TAG =
            Pattern.compile("^(listings|listing-sitemap|listing-TD-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4})$");
    private static final Pattern CODE = Pattern.compile("^TD-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}$");
    private static final Pattern URL_WORDS = Pattern.compile("^([a-z0-9]+(-[a-z0-9]+)*)?$");
    private static final String REVALIDATION_PATH = "/listing-pages/revalidation";
    private static final String USER_AGENT = "43space-listing-pages";

    private static final Logger log = LoggerFactory.getLogger(WebListingPagesAdapter.class);

    /**
     * The longest each step may take. One delivery makes both calls, so together they stay below the outbox's own limit
     * ({@code app.outbox.delivery.timeout}).
     *
     * @param connect opening a connection
     * @param signal  the whole signed call
     * @param check   the whole page check
     */
    record Timeouts(Duration connect, Duration signal, Duration check) {

        static final Timeouts PRODUCTION = new Timeouts(Duration.ofSeconds(2), Duration.ofSeconds(3), Duration.ofSeconds(5));
    }

    final Timeouts timeouts;
    private final URI originOrNull;
    private final String keyId;
    private final PrivateKey privateKey;
    private final HttpClient client;

    /** Off without an origin. */
    WebListingPagesAdapter(URI originOrNull, String keyId, PrivateKey privateKey, Timeouts timeouts) {
        this.originOrNull = originOrNull;
        this.keyId = keyId;
        this.privateKey = privateKey;
        this.timeouts = timeouts;
        this.client = originOrNull == null ? null : HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(timeouts.connect()).build();
    }

    /** No web app is configured: nothing may be called. */
    public static WebListingPagesAdapter off() {
        return new WebListingPagesAdapter(null, null, null, Timeouts.PRODUCTION);
    }

    /**
     * Bound to one web app.
     *
     * @param origin     scheme, host and optional port, nothing after them
     * @param keyId      the id the web app knows the public key by
     * @param privateKey an Ed25519 key
     */
    public static WebListingPagesAdapter to(URI origin, String keyId, PrivateKey privateKey) {
        return new WebListingPagesAdapter(origin, keyId, privateKey, Timeouts.PRODUCTION);
    }

    public boolean on() {
        return originOrNull != null;
    }

    /**
     * Drops every stored page of the tags. Returns only when the web app said so (204).
     *
     * @param tags 1 to 4 of {@code listings}, {@code listing-sitemap} and {@code listing-} with a code in upper case
     * @throws IllegalStateException any other answer or none: the pages may still be stored
     */
    public void drop(List<String> tags) {
        if (tags.isEmpty() || tags.size() > MAX_TAGS || !tags.stream().allMatch(tag -> TAG.matcher(tag).matches())) {
            throw new IllegalArgumentException("a page signal takes 1 to 4 tags of the known forms");
        }
        // The known forms hold no character JSON escapes
        byte[] body = tags.stream().collect(Collectors.joining("\",\"", "{\"tags\":[\"", "\"]}"))
                .getBytes(StandardCharsets.UTF_8);
        String timestamp = Long.toString(AppClock.currentUTC().getEpochSecond());
        HttpRequest request = request(REVALIDATION_PATH, timeouts.signal())
                .header("Content-Type", "application/json")
                .header("X-Sunvibe-Key-Id", keyId)
                .header("X-Sunvibe-Timestamp", timestamp)
                .header("X-Sunvibe-Signature", signature(timestamp, body))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
        int status = statusOf(request);
        if (status != DROPPED) {
            log.warn("LISTING_PAGE_REVALIDATION_FAILED status={}", status);
            throw new IllegalStateException("the web app did not drop the stored pages");
        }
    }

    /**
     * The HTTP status a listing's canonical page answers now, a redirect's own included, or 0 when no answer came.
     *
     * @param urlWords the words before the code in the address, empty when it has none
     * @param code     the listing's code as it is stored, in upper case
     */
    public int pageStatus(String urlWords, String code) {
        if (urlWords == null || !URL_WORDS.matcher(urlWords).matches() || code == null || !CODE.matcher(code).matches()) {
            throw new IllegalArgumentException("a page address needs its words and a code in their known forms");
        }
        String slug = (urlWords.isEmpty() ? "" : urlWords + "-") + code.toLowerCase(Locale.ROOT);
        return statusOf(request("/properties/" + slug, timeouts.check()).GET().build());
    }

    private HttpRequest.Builder request(String path, Duration timeout) {
        if (!on()) {
            throw new IllegalStateException("the page signal is off");
        }
        return HttpRequest.newBuilder(URI.create(originOrNull + path)).timeout(timeout).header("User-Agent", USER_AGENT);
    }

    /** Over the ASCII text {@code v1:<timestamp>:} and the raw body, in standard base64. */
    private String signature(String timestamp, byte[] body) {
        try {
            Signature signer = Signature.getInstance("Ed25519");
            signer.initSign(privateKey);
            signer.update(("v1:" + timestamp + ":").getBytes(StandardCharsets.US_ASCII));
            signer.update(body);
            return Base64.getEncoder().encodeToString(signer.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("the page signal could not be signed");
        }
    }

    private int statusOf(HttpRequest request) {
        try {
            return client.send(request, answer -> new UnreadBody()).statusCode();
        } catch (IOException noAnswer) {
            return NO_ANSWER;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("the call to the web app was interrupted");
        }
    }

    /** Is complete before a byte arrives and asks for none, so an endless or large body costs nothing. */
    private static final class UnreadBody implements HttpResponse.BodySubscriber<Void> {

        @Override
        public CompletionStage<Void> getBody() {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            subscription.cancel();
        }

        @Override
        public void onNext(List<ByteBuffer> unasked) {
            // Nothing was requested
        }

        @Override
        public void onError(Throwable afterTheStatus) {
            // The status is already answered
        }

        @Override
        public void onComplete() {
            // Complete from the start
        }
    }
}
