package vn.sunvibe.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.auth.core.domain.model.user.enums.RoleName;
import vn.sunvibe.property.core.application.shared.external.user.StaffContactPort;

/**
 * Which phones belong to staff accounts, through property-service's port on real rows (property-create BR-24; paper-owner
 * spec 7.5, PL-24, PS-12): the number is found in every stored form, for every staff role held now and whatever the
 * account's status, and a soft-deleted account has none. The annotations are {@link OwnerAccountPostgresTest}'s, so both
 * share one context. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class StaffContactAdapterPostgresTest {

	private static final Timestamp NOW = Timestamp.from(Instant.parse("2026-12-24T02:00:00Z"));
	/** The account has a phone key; every other form below is a username without one. */
	private static final String KEY = "key";
	private static final AtomicInteger SEQUENCE = new AtomicInteger();

	@Autowired
	private StaffContactPort staffContacts;

	@Autowired
	private JdbcTemplate jdbc;

	@AfterEach
	void removeAccounts() {
		jdbc.update("DELETE FROM user_roles WHERE user_id LIKE '01STAFFPG%'");
		jdbc.update("DELETE FROM users WHERE id LIKE '01STAFFPG%'");
	}

	/** {@code N}: the nine digits; {@code D}: the same with the marks people write between them. */
	@ParameterizedTest
	@ValueSource(strings = { KEY, "0N", "84N", "+84N", "0084N", "0D", "N" })
	void standings_eachStoredForm(String form) {
		String nine = number("70");
		account(form, nine, "ACTIVE", "SALE");

		assertEquals(Map.of(asked(nine), true), staffContacts.standings(Set.of(asked(nine))));
	}

	/** The nine digits of 0841234567 begin with 84 themselves, so no prefix may be cut off to compare them. */
	@Test
	void standings_numberThatStartsWith84_isFound() {
		String national = number("841");
		account("0N", national, "ACTIVE", "SALE");
		String international = number("841");
		account("84N", international, "ACTIVE", "SALE");

		assertEquals(Map.of(asked(national), true, asked(international), true),
				staffContacts.standings(Set.of(asked(national), asked(international))));
	}

	@Test
	void standings_everyStaffRole_isStaff() {
		Map<String, Boolean> expected = new LinkedHashMap<>();
		for (RoleName role : RoleName.STAFF) {
			String nine = number("71");
			account(KEY, nine, "ACTIVE", role.name());
			expected.put(asked(nine), true);
		}

		assertEquals(expected, staffContacts.standings(expected.keySet()));
	}

	@Test
	void standings_lockedOrTerminated_isStaff() {
		Map<String, Boolean> expected = new LinkedHashMap<>();
		for (String status : new String[] { "LOCK", "TERMINATED" }) {
			for (String form : new String[] { KEY, "0N" }) {
				String nine = number("72");
				account(form, nine, status, "SALE");
				expected.put(asked(nine), true);
			}
		}

		assertEquals(expected, staffContacts.standings(expected.keySet()));
	}

	@Test
	void standings_roleTakenAway_isNotStaff() {
		String nine = number("73");
		String user = account(KEY, nine, "ACTIVE", "SALE", "CUSTOMER");
		assertEquals(Map.of(asked(nine), true), staffContacts.standings(Set.of(asked(nine))));

		jdbc.update("DELETE FROM user_roles WHERE user_id = ? AND role_id = (SELECT id FROM roles WHERE name = 'SALE')", user);

		assertEquals(Map.of(asked(nine), false), staffContacts.standings(Set.of(asked(nine))));
	}

	@Test
	void standings_customer_isNotStaff() {
		String withKey = number("74");
		account(KEY, withKey, "ACTIVE", "CUSTOMER", "OWNER");
		String withoutKey = number("74");
		account("0N", withoutKey, "ACTIVE", "CUSTOMER", "OWNER");

		assertEquals(Map.of(asked(withKey), false, asked(withoutKey), false),
				staffContacts.standings(Set.of(asked(withKey), asked(withoutKey))));
	}

	/** PL-24: the number of a deleted account can belong to somebody else. */
	@Test
	void standings_softDeleted_isNotStaff() {
		String withKey = number("75");
		String withoutKey = number("75");
		for (String user : new String[] { account(KEY, withKey, "ACTIVE", "SALE"),
				account("0N", withoutKey, "ACTIVE", "SALE") }) {
			jdbc.update("UPDATE users SET deleted_at = ? WHERE id = ?", NOW, user);
		}

		assertEquals(Map.of(asked(withKey), false, asked(withoutKey), false),
				staffContacts.standings(Set.of(asked(withKey), asked(withoutKey))));
	}

	@Test
	void standings_unknownPhone_isNotStaff() {
		String nine = number("76");

		assertEquals(Map.of(asked(nine), false), staffContacts.standings(Set.of(asked(nine))));
	}

	/** Two legacy rows may hold one number in two typed forms; one staff role is enough. */
	@Test
	void standings_twoAccountsWithoutAKeyOnOneNumber_oneOfThemStaff_isStaff() {
		String nine = number("77");
		account("0N", nine, "ACTIVE", "CUSTOMER");
		account("+84N", nine, "ACTIVE", "SALE");

		assertEquals(Map.of(asked(nine), true), staffContacts.standings(Set.of(asked(nine))));
	}

	/** Nine national digits that begin with these and belong to no other account of this class. */
	private static String number(String firstDigits) {
		return firstDigits + String.format("%0" + (9 - firstDigits.length()) + "d", SEQUENCE.incrementAndGet());
	}

	/** The form property-service asks in. */
	private static String asked(String nineDigits) {
		return "+84" + nineDigits;
	}

	private String account(String form, String nine, String status, String... roles) {
		String id = String.format("01STAFFPG%017d", SEQUENCE.incrementAndGet());
		boolean keyed = KEY.equals(form);
		String username = keyed ? null
				: form.replace("N", nine).replace("D",
						nine.substring(0, 2) + "." + nine.substring(2, 5) + "-" + nine.substring(5));
		jdbc.update("INSERT INTO users (id, full_name, username, phone_key, password, kyc_status, user_status, created_date,"
				+ " last_update) VALUES (?, 'Staff phone test', ?, ?, 'hash', 'UNVERIFIED', ?, ?, ?)", id, username,
				keyed ? asked(nine) : null, status, NOW, NOW);
		for (String role : roles) {
			assertEquals(1, jdbc.update("INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE name = ?", id,
					role), role);
		}
		return id;
	}
}
