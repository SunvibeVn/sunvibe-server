package vn.sunvibe.auth.core.infrastructure.security.provider;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import vn.sunvibe.auth.core.testsupport.AuthTestUsers;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.io.Encoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import vn.sunvibe.auth.core.domain.model.user.aggregate.AppUser;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.model.user.vo.*;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class JWTProviderTest {

    private static final String SECRET = "bRPKQTY8NxXKMp8utgjOlU9SR5TugGss37yotjTNq64=";

    private final JWTProvider provider = new JWTProvider(SECRET, 60);

    private static AppUser user(UserStatus status, Email email) {
        AppUser user = AuthTestUsers.withPhone(UserId.create("id"), "Nguyen Van A", "0912345678", email,
                Password.create("hashed"), ProfileImage.create(null), null, new HashSet<>(Set.of("TENANT")),
                Instant.now());
        user.setUserStatus(status);
        return user;
    }

    private Claims claimsOf(String token) {
        return provider.validateTokenAndGetJws(token).orElseThrow().getPayload();
    }

    /** auth-email-access hardening spec 4.5, HS-12: HMAC-SHA256 needs a key of 256 bits (RFC 7518 section 3.2). */
    @Test
    void signingKey_31Bytes_refusedWithoutItsValue_32BytesAccepted() {
        String tooShort = Base64.getEncoder().encodeToString(new byte[31]);

        IllegalStateException refusal =
                assertThrows(IllegalStateException.class, () -> new JWTProvider(tooShort, 60));

        assertTrue(refusal.getMessage().contains("JWT_SECRET"));
        assertFalse(refusal.getMessage().contains(tooShort));
        assertDoesNotThrow(() -> new JWTProvider(Base64.getEncoder().encodeToString(new byte[32]), 60));
    }

    /** The refusal names the variable and holds nothing of the value, the text of the decoder included. */
    @ParameterizedTest
    @ValueSource(strings = {"not base64 at all, but long enough to be a key", "____________________________________________"})
    void signingKey_notBase64_refusedWithoutItsValue(String text) {
        IllegalStateException refusal = assertThrows(IllegalStateException.class, () -> new JWTProvider(text, 60));

        assertEquals("JWT_SECRET (app.jwt.secret) must be base64 of at least 32 bytes", refusal.getMessage());
        assertNull(refusal.getCause());
    }

    @Test
    void issue_rejectsLockedUser() {
        assertThrows(LockedException.class, () -> provider.issue(user(UserStatus.LOCK, null)));
    }

    @Test
    void issue_rejectsTerminatedUser() {
        assertThrows(DisabledException.class, () -> provider.issue(user(UserStatus.TERMINATED, null)));
    }

    @Test
    void issue_rejectsDeletedUser() {
        assertThrows(DisabledException.class, () -> provider.issue(user(UserStatus.DELETED, null)));
    }

    /** auth-email-access S-18: nothing reads the claim, and an address has no place in a token. */
    @Test
    void provider_noEmailClaim() {
        Claims claims = claimsOf(provider.issue(user(UserStatus.ACTIVE, Email.create("a@example.com"))));

        assertNull(claims.get("email"));
    }

    /** auth-email-access A-4: users.id is the identity, for an account without a phone too. */
    @Test
    void provider_subjectIsUserId() {
        AppUser user = user(UserStatus.ACTIVE, Email.create("a@example.com"));
        user.verifyPhone(Instant.now());
        user.setCredentialVersion(4);

        Claims claims = claimsOf(provider.issue(user));

        assertEquals("id", claims.getSubject());
        assertEquals("id", claims.get("uid", String.class));
        assertEquals(4L, claims.get(JWTProvider.CREDENTIAL_VERSION_CLAIM, Long.class));
        assertEquals(Set.of("ROLE_TENANT", "PHONE_VERIFIED"), Set.copyOf(claims.get("rol", List.class)));
    }

    @Test
    void provider_accountWithoutPhone_issues() {
        AppUser user = AppUser.registerWithEmail(UserId.create("id"), "Nguyen Van A", Email.create("a@example.com"),
                Password.create("hashed"), new HashSet<>(Set.of("TENANT")), Instant.now());

        assertEquals("id", claimsOf(provider.issue(user)).getSubject());
    }

    /** auth-login SV-242: the issuer of an access token is the name the owner chose (2026-11-19). */
    @Test
    void issue_activeUser_issuerIs43Space() {
        Claims claims = claimsOf(provider.issue(user(UserStatus.ACTIVE, null)));

        assertEquals("43Space", claims.getIssuer());
    }

    /**
     * What an access token is made of, apart from the value of {@code iss}: the algorithm, the header type, the
     * claims it carries and its lifetime.
     */
    @Test
    void issue_activeUser_tokenShapeIsHs256WithTheKnownClaimsAndLifetime() {
        Jws<Claims> jws = provider.validateTokenAndGetJws(provider.issue(user(UserStatus.ACTIVE, null))).orElseThrow();

        assertEquals("HS256", jws.getHeader().getAlgorithm());
        assertEquals("JWT", jws.getHeader().getType());
        Claims claims = jws.getPayload();
        assertEquals(Set.of("sub", "uid", "cv", "rol", "iss", "iat", "exp"), claims.keySet());
        assertEquals(Duration.ofMinutes(60),
                Duration.between(claims.getIssuedAt().toInstant(), claims.getExpiration().toInstant()));
    }

    /**
     * auth-login SV-242: the parser checks the signature and the expiry and not {@code iss} (such a check would be
     * a change of its own), so a token issued under the previous issuer name works until it expires.
     */
    @Test
    void validateTokenAndGetJws_tokenOfThePreviousIssuer_accepted() {
        Instant now = Instant.now();
        String token = Jwts.builder()
                .header().add("typ", JWTProvider.TOKEN_TYPE)
                .and()
                .subject("id")
                .claim(JWTProvider.USER_ID_CLAIM, "id")
                .claim(JWTProvider.CREDENTIAL_VERSION_CLAIM, 0L)
                .claim("rol", List.of("ROLE_TENANT"))
                .issuer("Nestify")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(Duration.ofMinutes(60))))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET)))
                .compact();

        Claims claims = provider.validateTokenAndGetJws(token).orElseThrow().getPayload();

        assertEquals("Nestify", claims.getIssuer());
        assertEquals("id", claims.getSubject());
    }

    /** auth-login SV-143: the log line of a refused token names the exception class and nothing of the token. */
    @ParameterizedTest
    @ValueSource(strings = {"{\"alg\":\"first\\r\\nsecond\"}", "{\"alg\":\"HS256\",\"crit\":[\"second\"]}", "second"})
    void validateTokenAndGetJws_unreadableHeader_logsTheExceptionClassOnly(String header) {
        Logger logger = (Logger) LoggerFactory.getLogger(JWTProvider.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            String token = Encoders.BASE64URL.encode(header.getBytes(StandardCharsets.UTF_8)) + ".e30.c2ln";

            assertTrue(provider.validateTokenAndGetJws(token).isEmpty());
        } finally {
            logger.detachAppender(logs);
        }

        assertEquals(1, logs.list.size());
        ILoggingEvent event = logs.list.getFirst();
        assertEquals(Level.WARN, event.getLevel());
        assertTrue(event.getFormattedMessage().matches("Rejected invalid access token: [A-Za-z]+Exception"),
                event.getFormattedMessage());
        assertNull(event.getThrowableProxy());
    }

    @Test
    void validateTokenAndGetJws_rejectsTokenSignedWithAnotherKey() {
        JWTProvider other = new JWTProvider("HM5Eo9BtYz7DTj8eSdV0Dn9CwAEgWoqjDFTxfcLXtvw=", 60);

        assertTrue(provider.validateTokenAndGetJws(other.issue(user(UserStatus.ACTIVE, null))).isEmpty());
    }
}
