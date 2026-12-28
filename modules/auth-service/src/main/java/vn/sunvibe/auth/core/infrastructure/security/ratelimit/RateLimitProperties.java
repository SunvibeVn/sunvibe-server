package vn.sunvibe.auth.core.infrastructure.security.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

/**
 * Per-client-IP request limits for sensitive public endpoints
 * ({@code app.security.rate-limit.*}).
 *
 * @param enabled     switch for the whole filter
 * @param rules       one limit per endpoint; requests to other paths are not limited
 * @param serviceKeys the service key of the web server and its next value (listing-search E07-S13 spec E07S13-D12):
 *                    a rate budget, never a credential; honoured only on a rule with a key limit. The values are only
 *                    held here; their form is checked where the filter is built
 */
@ConfigurationProperties(prefix = "app.security.rate-limit")
public record RateLimitProperties(@DefaultValue("true") boolean enabled, List<Rule> rules, ServiceKeys serviceKeys) {

    /** Bound from configuration; with a second constructor Spring Boot needs to be told which one. */
    @ConstructorBinding
    public RateLimitProperties {
        rules = rules == null ? List.of() : List.copyOf(rules);
        serviceKeys = serviceKeys == null ? new ServiceKeys(null, null) : serviceKeys;
    }

    /** Limits without a service key. */
    public RateLimitProperties(boolean enabled, List<Rule> rules) {
        this(enabled, rules, null);
    }

    /**
     * The current service key and the next one, so the web server's value can be replaced without a gap (E07S13-D12).
     * Null or blank is no key. The text of this record says only whether each is set, never a value.
     */
    public record ServiceKeys(String current, String next) {

        @Override
        public String toString() {
            return "ServiceKeys[current=" + setOrNone(current) + ", next=" + setOrNone(next) + "]";
        }

        private static String setOrNone(String key) {
            return key == null || key.isBlank() ? "none" : "set";
        }
    }

    /**
     * At most {@code limit} requests per {@code window} from one IP to
     * {@code method path}. Short bursts are allowed up to {@code limit}; the
     * allowance then refills evenly over the window (token bucket).
     * <p>
     * Rules with the same {@code bucket} share one allowance per IP: calling any of
     * them uses the same budget (auth-browser-session spec §3.8). Without a bucket
     * the rule has its own allowance.
     * <p>
     * A rule with a {@code keyLimit} honours the service key (listing-search E07-S13 spec E07S13-D12, D13): a request
     * with a valid key spends the budget of its visitor's IP, when it names one, then the key's own budget of
     * {@code keyLimit} per {@code window}.
     *
     * @param method   the method it limits; a rule of GET limits HEAD too, unless an earlier rule matches it
     * @param path     the path as Spring MVC routes it (a {@code PathPattern}), under {@value #API_PREFIX}: the
     *                 filter answers for that API only, so a rule for another path stops the start-up
     * @param bucket   optional name of the shared allowance; null when the rule has its own
     * @param keyLimit optional budget of the service key per window; null when the rule does not honour the key
     */
    public record Rule(String method, String path, int limit, Duration window, String bucket, Integer keyLimit) {

        private static final String API_PREFIX = "/api/v1/";

        /** Bound from configuration; with other constructors Spring Boot needs to be told which one. */
        @ConstructorBinding
        public Rule {
            if (method == null || path == null || !path.startsWith(API_PREFIX) || limit < 1 || window == null
                    || window.isNegative() || window.isZero() || (bucket != null && bucket.isBlank())
                    || (keyLimit != null && keyLimit < 1)) {
                throw new IllegalArgumentException("Invalid rate limit rule: " + method + " " + path
                        + " limit=" + limit + " window=" + window + " bucket=" + bucket + " keyLimit=" + keyLimit);
            }
        }

        /** A rule with its own allowance. */
        public Rule(String method, String path, int limit, Duration window) {
            this(method, path, limit, window, null, null);
        }

        /** A rule that does not honour the service key. */
        public Rule(String method, String path, int limit, Duration window, String bucket) {
            this(method, path, limit, window, bucket, null);
        }

        /** The key of this rule's allowance, before the client IP is appended. */
        public String bucketKey() {
            return bucket != null ? bucket : method + " " + path;
        }

        /** True when the rule honours the service key (E07S13-D12). */
        public boolean keyed() {
            return keyLimit != null;
        }
    }
}
