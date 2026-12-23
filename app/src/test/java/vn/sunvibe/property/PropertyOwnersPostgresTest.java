package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.policy.intake.AddressNormalizer;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository.HoldingFacts;

/**
 * The owners of a home as its ownership rows name them on a day: accounts and landlord records (property-create paper-owner
 * spec 4.3). Needs Docker.
 */
class PropertyOwnersPostgresTest extends IntakeApiTestBase {

	private static final LocalDate DAY = LocalDate.of(2026, 12, 1);
	private static final LocalDate BEFORE = LocalDate.of(2026, 1, 1);

	@Autowired
	private InventoryReadRepository inventory;

	private final List<String> records = new ArrayList<>();

	@Override
	String phonePrefix() {
		return "0833";
	}

	@AfterAll
	void deleteRecords() {
		for (String record : records) {
			jdbc.update("delete from property_ownerships where party_id = ?", record);
			jdbc.update("delete from landlord_parties where id = ?", record);
		}
	}

	private String record() {
		String id = ids.generateId();
		Timestamp now = Timestamp.from(Instant.parse("2026-11-01T02:00:00Z"));
		jdbc.update("insert into landlord_parties (id, full_name, phone, state, checked_at, created_by_user_id, name_by_user_id,"
						+ " phone_by_user_id, created_at, updated_at) values (?, 'Record Holder', ?, 'ACTIVE', ?, ?, ?, ?, ?, ?)", id,
				String.format("+84833%06d", SEQUENCE.incrementAndGet()), now, sale.userId(), sale.userId(), sale.userId(), now,
				now);
		records.add(id);
		return id;
	}

	private String home() {
		String street = unique("Owner Rows");
		return property(ids.generateId(), WARD, "Hải Châu", street, "HOUSE", AddressNormalizer.normalize(street));
	}

	private void row(String propertyId, OwnerRef holder, String relation, LocalDate from, LocalDate toOrNull) {
		jdbc.update("insert into property_ownerships (id, property_id, user_id, party_id, relation_type, verification_state,"
						+ " valid_from, valid_to, created_at) values (?, ?, ?, ?, ?, 'VERIFIED', ?, ?, ?)", ids.generateId(), propertyId,
				holder.isParty() ? null : holder.id(), holder.isParty() ? holder.id() : null, relation, from, toOrNull,
				Timestamp.from(Instant.parse("2026-01-01T00:00:00Z")));
	}

	@Test
	void currentOwners_userTwice_once() {
		String home = home();
		OwnerRef user = OwnerRef.user(ids.generateId());
		row(home, user, "OWNER", BEFORE, null);
		row(home, user, "OWNER", DAY, null);

		assertEquals(List.of(user), inventory.currentOwners(home, DAY));
	}

	/** Two rows that name one record say more than one owner, so each of them counts. */
	@Test
	void currentOwners_recordTwice_twoRows() {
		String home = home();
		OwnerRef party = OwnerRef.party(record());
		row(home, party, "OWNER", BEFORE, null);
		row(home, party, "OWNER", DAY, null);

		assertEquals(List.of(party, party), inventory.currentOwners(home, DAY));
	}

	@Test
	void currentOwners_rowsNotValidToday_leftOut() {
		String home = home();
		OwnerRef party = OwnerRef.party(record());
		row(home, party, "OWNER", BEFORE, null);
		row(home, OwnerRef.party(record()), "OWNER", BEFORE, DAY.minusDays(1));
		row(home, OwnerRef.party(record()), "OWNER", DAY.plusDays(1), null);
		row(home, OwnerRef.party(record()), "CO_OWNER", BEFORE, null);
		row(home, OwnerRef.user(ids.generateId()), "OWNER", BEFORE, DAY.minusDays(1));

		assertEquals(List.of(party), inventory.currentOwners(home, DAY));
	}

	@Test
	void currentOwnersOf_sameAsOneByOne() {
		String ofUsers = home();
		Stream.of(ids.generateId(), ids.generateId()).forEach(id -> row(ofUsers, OwnerRef.user(id), "OWNER", BEFORE, null));
		String ofARecord = home();
		row(ofARecord, OwnerRef.party(record()), "OWNER", BEFORE, null);
		String ofBoth = home();
		row(ofBoth, OwnerRef.party(record()), "OWNER", BEFORE, null);
		row(ofBoth, OwnerRef.user(ids.generateId()), "OWNER", BEFORE, null);
		String ofNobody = home();
		List<String> homes = List.of(ofUsers, ofARecord, ofBoth, ofNobody);
		Map<String, List<OwnerRef>> oneByOne = new LinkedHashMap<>();
		homes.forEach(home -> oneByOne.put(home, inventory.currentOwners(home, DAY)));

		Map<String, List<OwnerRef>> atOnce = inventory.currentOwnersOf(homes, DAY);

		assertEquals(List.of(2, 1, 2, 0), homes.stream().map(home -> oneByOne.get(home).size()).toList());
		assertFalse(atOnce.containsKey(ofNobody));
		homes.forEach(home -> assertEquals(oneByOne.get(home), atOnce.getOrDefault(home, List.of())));
		assertEquals(Map.of(), inventory.currentOwnersOf(List.of(), DAY));
	}

	@Test
	void holdings_ofARecord_nameTheRecord() {
		String home = home();
		String party = record();
		String user = ids.generateId();
		row(home, OwnerRef.party(party), "OWNER", BEFORE, null);
		row(home, OwnerRef.user(user), "CO_OWNER", BEFORE, null);
		List<HoldingFacts> expected = List.of(new HoldingFacts(user, "CO_OWNER", "VERIFIED", null),
				new HoldingFacts(null, "OWNER", "VERIFIED", party));

		assertEquals(expected, inventory.holdingsOn(home, DAY));
		assertEquals(Map.of(home, expected), inventory.holdingsOf(List.of(home), DAY));
		assertEquals(List.of(OwnerRef.user(user), OwnerRef.party(party)),
				inventory.holdingsOn(home, DAY).stream().map(HoldingFacts::owner).toList());
		inventory.holdingsOn(home, DAY).forEach(holding -> {
			assertFalse(holding.toString().contains(party), holding.toString());
			assertFalse(holding.toString().contains(user), holding.toString());
		});
	}
}
