package vn.sunvibe.integration;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.util.UriUtils;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import vn.sunvibe.listing.core.application.shared.external.imagehost.ImageHostPort;
import vn.sunvibe.listing.core.application.shared.external.imagehost.ImageHostUnavailableException;

/**
 * The image domain of the public photos (listing-publish E06-S14 spec 5.9, E06S14-D10): purges addresses through Cloudflare's
 * API and asks what an address answers. {@code ListingImageHostConfig} decides at start-up which of three it is: none, the
 * small server of the local store, which has no edge to purge, or Cloudflare.
 * <p>
 * An address is the base URL and the key, each segment of it encoded, so a key of any form stays one path on that host. A
 * redirect is never followed, and every call ends within the time its caller has left. The answer of a purge is untrusted and
 * read up to a small limit; that of an address is not read. A log line is a fixed code with the HTTP status, 0 when no whole
 * answer came; neither it nor an exception holds an address, a key, the zone, the token or a body.
 */
public class CloudflareImageHostAdapter implements ImageHostPort {

	private static final int OK = 200;
	private static final int ASKED_AT_ONCE = 10;
	private static final int MAX_ANSWER_BYTES = 64 * 1024;
	private static final String USER_AGENT = "43space-listing-images";
	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final Logger log = LoggerFactory.getLogger(CloudflareImageHostAdapter.class);

	/**
	 * The longest each step may take; a caller with less time left makes it shorter.
	 *
	 * @param connect opening a connection
	 * @param call    one purge, or the question for one address
	 */
	record Timeouts(Duration connect, Duration call) {

		static final Timeouts PRODUCTION = new Timeouts(Duration.ofSeconds(2), Duration.ofSeconds(10));
	}

	final Timeouts timeouts;
	private final URI baseUrlOrNull;
	private final URI purgeOrNull;
	private final String purgeToken;
	private final HttpClient client;
	/** One purge at a time for each instance, in the order asked: how many calls the plan allows is not known (EG-1). */
	private final Semaphore purging = new Semaphore(1, true);

	/** Not configured without a base URL; nothing to purge without an API address. */
	CloudflareImageHostAdapter(URI baseUrlOrNull, URI apiUrlOrNull, String zoneId, String purgeToken, Timeouts timeouts) {
		this.baseUrlOrNull = baseUrlOrNull;
		this.purgeOrNull = apiUrlOrNull == null ? null
				: URI.create(apiUrlOrNull + "/zones/" + encoded(zoneId) + "/purge_cache");
		this.purgeToken = purgeToken;
		this.timeouts = timeouts;
		this.client = baseUrlOrNull == null ? null : HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
				.followRedirects(HttpClient.Redirect.NEVER).connectTimeout(timeouts.connect()).build();
	}

	/** There is no public store: nothing may be called. */
	public static CloudflareImageHostAdapter notConfigured() {
		return new CloudflareImageHostAdapter(null, null, null, null, Timeouts.PRODUCTION);
	}

	/** The local store's own server: a purge does nothing, and an address is asked as everywhere. */
	public static CloudflareImageHostAdapter local(URI baseUrl) {
		return new CloudflareImageHostAdapter(baseUrl, null, null, null, Timeouts.PRODUCTION);
	}

	/**
	 * The image domain in a zone of Cloudflare.
	 *
	 * @param baseUrl    scheme, host and optional port of the image domain, nothing after them
	 * @param apiUrl     Cloudflare's API, without a slash after it
	 * @param purgeToken a token that may purge this zone and nothing else
	 */
	public static CloudflareImageHostAdapter cloudflare(URI baseUrl, URI apiUrl, String zoneId, String purgeToken) {
		return new CloudflareImageHostAdapter(baseUrl, apiUrl, zoneId, purgeToken, Timeouts.PRODUCTION);
	}

	@Override
	public void purge(Collection<String> keys, Duration atMost) {
		if (keys.size() > MAX_KEYS_PER_PURGE) {
			throw new IllegalArgumentException("a purge takes at most " + MAX_KEYS_PER_PURGE + " keys");
		}
		requireConfigured();
		if (purgeOrNull == null || keys.isEmpty()) {
			return;
		}
		byte[] body = JSON.writeValueAsBytes(Map.of("files", keys.stream().map(this::addressOf).toList()));
		int status = NO_ANSWER;
		boolean purged = false;
		try {
			long deadline = deadlineIn(shorter(atMost, timeouts.call()));
			if (purging.tryAcquire(leftUntil(deadline).toNanos(), TimeUnit.NANOSECONDS)) {
				try {
					HttpResponse<byte[]> answer = purgeAnswerOrNull(body, deadline);
					status = answer == null ? NO_ANSWER : answer.statusCode();
					purged = status == OK && saysSuccess(answer.body());
				} finally {
					purging.release();
				}
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		if (!purged) {
			log.warn("LISTING_IMAGE_PURGE_FAILED status={}", status);
			throw new ImageHostUnavailableException();
		}
	}

	@Override
	public Map<String, Integer> statuses(Collection<String> keys, Duration atMost) {
		requireConfigured();
		List<String> all = List.copyOf(new LinkedHashSet<>(keys));
		long deadline = deadlineIn(atMost);
		Map<String, Integer> statuses = new LinkedHashMap<>();
		for (int from = 0; from < all.size(); from += ASKED_AT_ONCE) {
			ask(all.subList(from, Math.min(from + ASKED_AT_ONCE, all.size())), deadline, statuses);
		}
		return statuses;
	}

	private void requireConfigured() {
		if (baseUrlOrNull == null) {
			throw new ImageHostUnavailableException();
		}
	}

	private HttpResponse<byte[]> purgeAnswerOrNull(byte[] body, long deadline) throws InterruptedException {
		Duration left = leftUntil(deadline);
		if (!left.isPositive()) {
			return null;
		}
		HttpRequest request = HttpRequest.newBuilder(purgeOrNull).timeout(left).header("User-Agent", USER_AGENT)
				.header("Authorization", "Bearer " + purgeToken).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
		return answerOrNull(client.sendAsync(request,
				answer -> new LimitedBody(answer.statusCode() == OK ? MAX_ANSWER_BYTES : 0)), deadline);
	}

	/** Asks these addresses side by side and waits for all of them. */
	private void ask(List<String> keys, long deadline, Map<String, Integer> statuses) {
		Duration left = shorter(leftUntil(deadline), timeouts.call());
		long callsEnd = deadlineIn(left);
		Map<String, CompletableFuture<HttpResponse<byte[]>>> calls = new LinkedHashMap<>();
		if (left.isPositive()) {
			keys.forEach(key -> calls.put(key, client.sendAsync(HttpRequest.newBuilder(URI.create(addressOf(key))).timeout(left)
					.header("User-Agent", USER_AGENT).GET().build(), answer -> new LimitedBody(0))));
		}
		try {
			for (String key : keys) {
				HttpResponse<byte[]> answer = calls.containsKey(key) ? answerOrNull(calls.get(key), callsEnd) : null;
				statuses.put(key, answer == null ? NO_ANSWER : answer.statusCode());
			}
		} catch (InterruptedException e) {
			calls.values().forEach(call -> call.cancel(true));
			Thread.currentThread().interrupt();
			throw new ImageHostUnavailableException();
		}
	}

	/** The whole answer, its body included, or null when it did not come in time; the call is ended then. */
	private static HttpResponse<byte[]> answerOrNull(CompletableFuture<HttpResponse<byte[]>> call, long deadline)
			throws InterruptedException {
		try {
			return call.get(Math.max(0, leftUntil(deadline).toNanos()), TimeUnit.NANOSECONDS);
		} catch (ExecutionException | CancellationException noAnswer) {
			return null;
		} catch (TimeoutException | InterruptedException e) {
			call.cancel(true);
			if (e instanceof InterruptedException interrupted) {
				throw interrupted;
			}
			return null;
		}
	}

	private static boolean saysSuccess(byte[] body) {
		try {
			JsonNode success = JSON.readTree(body).path("success");
			return success.isBoolean() && success.booleanValue();
		} catch (JacksonException e) {
			return false;
		}
	}

	private String addressOf(String key) {
		return Arrays.stream(key.split("/", -1)).map(CloudflareImageHostAdapter::encoded)
				.collect(Collectors.joining("/", baseUrlOrNull + "/", ""));
	}

	/** A segment of dots alone would lead out of its folder, so its dots are encoded too. */
	private static String encoded(String segment) {
		return segment.equals(".") || segment.equals("..") ? segment.replace(".", "%2E")
				: UriUtils.encode(segment, StandardCharsets.UTF_8);
	}

	private static Duration shorter(Duration one, Duration other) {
		return one.compareTo(other) < 0 ? one : other;
	}

	private static long deadlineIn(Duration left) {
		return System.nanoTime() + left.toNanos();
	}

	private static Duration leftUntil(long deadline) {
		return Duration.ofNanos(deadline - System.nanoTime());
	}

	/** Collects a body up to a limit and fails above it; with the limit 0 it is complete before a byte arrives and asks for none. */
	private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {

		private final int limit;
		private final ByteArrayOutputStream content = new ByteArrayOutputStream();
		private final CompletableFuture<byte[]> body = new CompletableFuture<>();
		private Flow.Subscription subscription;

		LimitedBody(int limit) {
			this.limit = limit;
			if (limit == 0) {
				body.complete(new byte[0]);
			}
		}

		@Override
		public CompletionStage<byte[]> getBody() {
			return body;
		}

		@Override
		public void onSubscribe(Flow.Subscription given) {
			subscription = given;
			if (limit == 0) {
				given.cancel();
			} else {
				given.request(1);
			}
		}

		@Override
		public void onNext(List<ByteBuffer> pieces) {
			for (ByteBuffer piece : pieces) {
				if (content.size() + piece.remaining() > limit) {
					subscription.cancel();
					body.completeExceptionally(new IOException("the answer is larger than its limit"));
					return;
				}
				byte[] bytes = new byte[piece.remaining()];
				piece.get(bytes);
				content.write(bytes, 0, bytes.length);
			}
			subscription.request(1);
		}

		@Override
		public void onError(Throwable broken) {
			body.completeExceptionally(broken);
		}

		@Override
		public void onComplete() {
			body.complete(content.toByteArray());
		}
	}
}
