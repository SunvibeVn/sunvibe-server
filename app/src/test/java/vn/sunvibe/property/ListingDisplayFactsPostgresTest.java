package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.usecase.ListingEvaluationUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingPublicListQuery;
import vn.sunvibe.listing.core.application.usecase.ListingPublicQueryUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingSitemapQueryUseCase;

/**
 * What the reads of the public answer from the facts of brokerage and property, whatever number of reads brings them
 * (listing BR-4; listing-publish BR-11; ADR-012 decision 2; SV-362): each reason to hide a listing hides it from the
 * detail, the list and the sitemap feed, and from the listing job, while another listing stays shown; a change committed
 * while a read runs is not in its answer, which is that of one snapshot; and the job, whose chunk reads no snapshot, sees a
 * unit that is taken between its two reads of property. The use cases run on the test thread, so that
 * {@link StatementCounter} can commit the change just before a statement. Its imports and properties are those of
 * {@link ListingPublicReadStatementsPostgresTest}, so the classes share one context. Needs Docker.
 */
@Import(StatementCounter.Config.class)
class ListingDisplayFactsPostgresTest extends ListingPublicationApiTestBase {

	/** property's read of the units with their availability, the first statement of its read 1 (ADR-012 decision 2). */
	private static final String UNITS_READ = "u.availability_state from units u where u.id in";
	private static final String NOBODY = "01JNBDY0000000000000000000";

	@Autowired
	private StatementCounter counter;

	@Autowired
	private ListingPublicQueryUseCase publicReads;

	@Autowired
	private ListingSitemapQueryUseCase feed;

	@Autowired
	private ListingEvaluationUseCase evaluation;

	@Override
	String phonePrefix() {
		return "0794";
	}

	/** Every run leaves its released lease row; the classes of this context share one database. */
	@AfterEach
	void deleteLease() {
		jdbc.update("delete from listing_evaluation_leases");
	}

	// ==================== every reason to hide ====================

	/** One cause that hides the listing: what sets it, and what takes it back. The job archives the listing of an ended one. */
	private record Cause(String name, boolean endsAgreement, Runnable set, Runnable undo) {
	}

	/**
	 * listing BR-4, listing-publish BR-11: every reason the rule knows, one after another on the second of two shown
	 * listings. Each hides it everywhere and nothing else, and it is shown again once the cause is gone.
	 */
	@Test
	void everyReasonToHide_hidesOnEveryReadAndNothingElse() throws Exception {
		String first = live().listingId();
		Drafting second = live();
		String listing = second.listingId();
		List<String> expected = new ArrayList<>();
		List<String> found = new ArrayList<>();
		for (Cause cause : causes(second)) {
			boolean job = !cause.endsAgreement();
			cause.set().run();
			expected.add(cause.name() + ": " + verdicts(false, job) + ", the other " + verdicts(true, job));
			found.add(cause.name() + ": " + verdictsOf(listing, job) + ", the other " + verdictsOf(first, job));
			cause.undo().run();
			expected.add(cause.name() + " undone: " + verdicts(true, job));
			found.add(cause.name() + " undone: " + verdictsOf(listing, job));
		}

		assertEquals(expected, found);
	}

	private List<Cause> causes(Drafting drafting) {
		Chain chain = drafting.chain();
		String listing = drafting.listingId();
		String agreement = chain.agreementId();
		String owner = chain.owner().userId();
		String suspension = ids.generateId();
		String holding = ids.generateId();
		Map<String, Object> version = jdbc.queryForMap("select status, basis_intake_id, monthly_rent_amount from"
				+ " brokerage_agreement_versions where agreement_id = ? and version_no = 1", agreement);
		String intake = (String) version.get("basis_intake_id");
		String availability = jdbc.queryForObject("select availability from inventory_intakes where id = ?", String.class, intake);
		String targetMode = jdbc.queryForObject("select target_mode from inventory_intakes where id = ?", String.class, intake);
		String targetProperty = jdbc.queryForObject("select target_property_id from inventory_intakes where id = ?", String.class,
				intake);
		String leadStatus = jdbc.queryForObject("select status from owner_leads where id = ?", String.class, chain.leadId());
		String ownerStatus = jdbc.queryForObject("select user_status from users where id = ?", String.class, owner);
		List<Cause> causes = new ArrayList<>();
		// listing BR-4 (a): the stored state
		causes.add(cause("listing paused", "update listings set state = ? where id = ?", "PAUSED", "PUBLISHED", listing));
		// (b): the right to advertise, each group of brokerage-agreement BR-12 and BR-13
		causes.add(cause("no such agreement", "update listings set agreement_id = ? where id = ?", NOBODY, agreement, listing));
		causes.add(cause("agreement on another unit", "update brokerage_agreements set unit_id = ? where id = ?", NOBODY,
				chain.unitId(), agreement));
		causes.add(cause("agreement drafting", "update brokerage_agreements set status = ? where id = ?", "DRAFTING", "ACTIVE",
				agreement));
		causes.add(cause("agreement suspended", "update brokerage_agreements set status = ? where id = ?", "SUSPENDED", "ACTIVE",
				agreement));
		causes.add(new Cause("agreement terminated", true, one("update brokerage_agreements set status = 'TERMINATED' where id = ?",
				agreement), one("update brokerage_agreements set status = 'ACTIVE' where id = ?", agreement)));
		causes.add(new Cause("agreement ended yesterday", true,
				() -> movePeriod(agreement, 1, today().minusMonths(1), today().minusDays(1)),
				() -> movePeriod(agreement, 1, today(), today().plusMonths(6))));
		causes.add(new Cause("agreement not started", false, () -> {
			one("update brokerage_agreement_versions set status = 'ACTIVATED' where agreement_id = ? and version_no = 1", agreement).run();
			movePeriod(agreement, 1, today().plusDays(1), today().plusMonths(6));
		}, () -> {
			one("update brokerage_agreement_versions set status = ? where agreement_id = ? and version_no = 1",
					version.get("status"), agreement).run();
			movePeriod(agreement, 1, today(), today().plusMonths(6));
		}));
		causes.add(cause("basis no result of the unit",
				"update brokerage_agreement_versions set basis_intake_id = ? where agreement_id = ? and version_no = 1", NOBODY,
				intake, agreement));
		causes.add(cause("basis lead on hold", "update owner_leads set status = ? where id = ?", "ON_HOLD", leadStatus,
				chain.leadId()));
		causes.add(new Cause("unit suspended", false,
				one("insert into inventory_suspensions (id, lead_id, intake_id, unit_id, reason, created_by_user_id, created_at)"
						+ " values (?, ?, ?, ?, 'Room only', ?, ?)", suspension, chain.leadId(), intake, chain.unitId(),
						manager.userId(), Timestamp.from(Instant.now())),
				one("delete from inventory_suspensions where id = ?", suspension)));
		causes.add(new Cause("a second owner of the home", false,
				one("insert into property_ownerships (id, property_id, user_id, relation_type, verification_state, valid_from,"
						+ " valid_to, created_at) values (?, ?, ?, 'OWNER', 'UNVERIFIED', ?, null, ?)", holding,
						chain.propertyId(), NOBODY, Date.valueOf(today()), Timestamp.from(Instant.now())),
				one("delete from property_ownerships where id = ?", holding)));
		causes.add(cause("agreement of another owner", "update brokerage_agreements set owner_user_id = ? where id = ?", NOBODY,
				owner, agreement));
		causes.add(new Cause("owner's account locked", false, one("update users set user_status = 'LOCK' where id = ?", owner),
				() -> {
					one("update users set user_status = ? where id = ?", ownerStatus, owner).run();
					jdbc.update("update inventory_owner_proofs set sign_in_losses = (select sign_in_losses from users where id = ?)"
							+ " where user_id = ?", owner, owner);
				}));
		// (c): the terms in effect are no longer the published ones
		causes.add(new Cause("another rent in effect", false,
				one("update brokerage_agreement_versions set monthly_rent_amount = monthly_rent_amount + 1 where agreement_id = ?"
						+ " and version_no = 1", agreement),
				one("update brokerage_agreement_versions set monthly_rent_amount = ? where agreement_id = ? and version_no = 1",
						version.get("monthly_rent_amount"), agreement)));
		// (d): the unit
		for (String taken : List.of("OCCUPIED", "MAINTENANCE", "BLOCKED")) {
			causes.add(cause("unit " + taken, "update units set availability_state = ? where id = ?", taken, "AVAILABLE",
					chain.unitId()));
		}
		causes.add(new Cause("intake says occupied", false,
				one("update inventory_intakes set target_mode = 'LINK', target_property_id = result_property_id,"
						+ " availability = replace(availability, 'VACANT', 'OCCUPIED') where id = ?", intake),
				one("update inventory_intakes set target_mode = ?, target_property_id = ?, availability = ? where id = ?",
						targetMode, targetProperty, availability, intake)));
		// (e): the freshness
		causes.add(cause("confirmed 15 days ago", "update listings set freshness_confirmed_on = ? where id = ?",
				Date.valueOf(today().minusDays(15)), Date.valueOf(today()), listing));
		causes.add(cause("last contact not valid", "update listings set freshness_latest_valid = ? where id = ?", false, true,
				listing));
		return causes;
	}

	private Cause cause(String name, String update, Object set, Object undo, String id) {
		return new Cause(name, false, one(update, set, id), one(update, undo, id));
	}

	/** The write of exactly one row. */
	private Runnable one(String sql, Object... values) {
		return () -> assertEquals(1, jdbc.update(sql, values), sql);
	}

	private static String verdicts(boolean shown, boolean job) {
		String verdict = shown ? "shown" : "hidden";
		return "detail " + verdict + ", list " + verdict + ", feed " + verdict + (job ? ", job " + verdict : "");
	}

	private String verdictsOf(String listingId, boolean job) {
		String found = "";
		for (Map.Entry<String, Predicate<String>> read : reads().entrySet()) {
			found += (found.isEmpty() ? "" : ", ") + read.getKey() + " " + (read.getValue().test(codeOf(listingId)) ? "shown" : "hidden");
		}
		if (job) {
			evaluation.runOnce();
			found += ", job " + (storedVisible(listingId) ? "shown" : "hidden");
		}
		return found;
	}

	/** The reads of the public by name; each answers whether it shows the listing of the code. */
	private Map<String, Predicate<String>> reads() {
		Map<String, Predicate<String>> reads = new LinkedHashMap<>();
		reads.put("detail", code -> {
			try {
				return publicReads.publicListing(code).code().equals(code);
			} catch (ListingNotFoundException hidden) {
				return false;
			}
		});
		reads.put("list", code -> publicReads.publicListings(ListingPublicListQuery.unfiltered(1)).cards().stream()
				.anyMatch(card -> card.code().equals(code)));
		reads.put("feed", code -> feed.sitemapEntries(null).entries().stream().anyMatch(entry -> entry.code().equals(code)));
		return reads;
	}

	// ==================== a change committed while a read runs ====================

	/**
	 * ADR-012 decision 2: a read of the public answers from the snapshot of its first statement. What hides the listing by
	 * property and by the owner's account together, and the unit free again, are each committed before every single
	 * statement of each read in turn: before the first one the answer has the change, before any later one it does not, so
	 * no part of the facts is newer than another, whichever statement reads it.
	 */
	@Test
	void changeCommittedBeforeAnyStatement_publicReadAnswersFromItsFirst() throws Exception {
		Drafting drafting = live();
		String unit = drafting.chain().unitId();
		String owner = drafting.chain().owner().userId();
		String ownerStatus = jdbc.queryForObject("select user_status from users where id = ?", String.class, owner);
		String code = codeOf(drafting.listingId());
		Runnable taken = () -> unitAvailability(unit, "OCCUPIED");
		Runnable free = () -> unitAvailability(unit, "AVAILABLE");
		Runnable takenAndLocked = () -> {
			taken.run();
			one("update users set user_status = 'LOCK' where id = ?", owner).run();
		};
		Runnable freeAndUnlocked = () -> {
			free.run();
			one("update users set user_status = ? where id = ?", ownerStatus, owner).run();
			jdbc.update("update inventory_owner_proofs set sign_in_losses = (select sign_in_losses from users where id = ?)"
					+ " where user_id = ?", owner, owner);
		};

		List<String> wrong = new ArrayList<>();
		for (Map.Entry<String, Predicate<String>> read : reads().entrySet()) {
			wrong.addAll(notFromTheFirst(read, code, "unit taken and owner locked", takenAndLocked, freeAndUnlocked));
			taken.run();
			wrong.addAll(notFromTheFirst(read, code, "unit free again", free, taken));
			free.run();
		}

		assertEquals(List.of(), wrong);
	}

	/** The statements of the read before which the committed change gives another answer than one snapshot would. */
	private List<String> notFromTheFirst(Map.Entry<String, Predicate<String>> read, String code, String name, Runnable change,
			Runnable undo) {
		boolean before = read.getValue().test(code);
		change.run();
		boolean after = read.getValue().test(code);
		undo.run();
		List<String> wrong = new ArrayList<>();
		if (before == after) {
			wrong.add(read.getKey() + ", " + name + ": the change changes nothing");
		}
		boolean[] shown = new boolean[1];
		int statement = 1;
		while (counter.interrupted(() -> shown[0] = read.getValue().test(code), "", statement, change)) {
			undo.run();
			if (shown[0] != (statement == 1 ? after : before)) {
				wrong.add(read.getKey() + ", " + name + " before statement " + statement + ": " + (shown[0] ? "shown" : "hidden"));
			}
			statement++;
		}
		if (statement < 10) {
			wrong.add(read.getKey() + ", " + name + ": only " + (statement - 1) + " statements");
		}
		return wrong;
	}

	/**
	 * listing-publish E06-S7c spec E06S7c-D3: a chunk of the job reads in READ COMMITTED, so its second read of property sees
	 * what was committed after the first. A unit taken in between is stored hidden by this run, not by the next one: the
	 * reason why the job keeps the two reads (SV-362).
	 */
	@Test
	void unitTakenBetweenTheJobsTwoReads_storedHiddenByThisRun() throws Exception {
		Drafting drafting = live();
		evaluation.runOnce();
		boolean before = storedVisible(drafting.listingId());

		boolean between = counter.interrupted(evaluation::runOnce, UNITS_READ, 2,
				() -> unitAvailability(drafting.chain().unitId(), "OCCUPIED"));

		assertAll(
				() -> assertTrue(before, "shown before the unit is taken"),
				() -> assertTrue(between, "the job reads the units twice"),
				() -> assertEquals(false, storedVisible(drafting.listingId()), "stored by the run that met the change"));
	}

	private boolean storedVisible(String listingId) {
		return jdbc.queryForObject("select visible from listing_public_fingerprints where listing_id = ?", Boolean.class,
				listingId);
	}

	private String codeOf(String listingId) {
		return jdbc.queryForObject("select code from listings where id = ?", String.class, listingId);
	}

	/** A shown listing, as {@code ListingEvaluationStatementsPostgresTest.live} makes one. */
	private Drafting live() throws Exception {
		Drafting drafting = waitingApproval();
		putLiveOk(drafting.listingId());
		return drafting;
	}
}
