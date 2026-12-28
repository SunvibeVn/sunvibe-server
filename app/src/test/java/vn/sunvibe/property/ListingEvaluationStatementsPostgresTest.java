package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import vn.sunvibe.listing.core.application.usecase.ListingEvaluationUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingSignalUseCase;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;

/**
 * The statements of the listing job on PostgreSQL (listing-publish E06-S7c spec E06S7c-D10, A-2; criteria LJ-12, LJ-25;
 * ADR-012 decision 2: a number that does not grow with the set): counted by {@link StatementCounter} around the use case
 * on the test thread, on which the run's templates run. A run over unchanged listings counts the same for one listing as
 * for three; each changed listing adds its write and its append; an empty set runs no statement. Its imports and
 * properties are those of {@link ListingPublicReadStatementsPostgresTest}, so the classes share one context. Needs
 * Docker.
 */
@Import(StatementCounter.Config.class)
class ListingEvaluationStatementsPostgresTest extends ListingPublicationApiTestBase {

	/**
	 * Spec A-2: a run whose fingerprints are unchanged, measured on the first green run (plan E06S7c-P11, 2026-11-29):
	 * the claim, the pages, the candidates and their fees, E05's and property's set reads, the release; plus the archive
	 * pass of listing-publish E06-S9 (spec E06S9-D9, measured on its first green run, 2026-11-29): its page statement and
	 * E05's standings read, six statements together; plus survey's read 3 of the chunk's visible listings, the KT-1 dates
	 * (listing-detail E07-S3 spec E07S3-D11, LE-7: one statement a chunk). Property's read of the units is in it twice on
	 * purpose (SV-362): a chunk reads no snapshot, and the second read sees a unit taken after the first
	 * ({@link ListingDisplayFactsPostgresTest}).
	 */
	private static final long MEASURED = 57;
	/** Spec A-2: the statements one changed listing adds, its write and its append, measured on the first green run. */
	private static final long PER_CHANGED = 2;

	@Autowired
	private StatementCounter counter;

	@Autowired
	private ListingEvaluationUseCase evaluation;

	@Autowired
	private ListingSignalUseCase signals;

	@Autowired
	private ListingDomainRepository listings;

	@Override
	String phonePrefix() {
		return "0863";
	}

	/** Every run leaves its released lease row; the classes of this context share one database. */
	@AfterEach
	void deleteLease() {
		jdbc.update("DELETE FROM listing_evaluation_leases");
	}

	/** LJ-12: a run over one unchanged listing and a run over three count the same statements. */
	@Test
	void run_threeUnchanged_sameAsOne() throws Exception {
		live();
		evaluation.runOnce();
		long one = counter.count(evaluation::runOnce);
		live();
		live();
		evaluation.runOnce();
		long three = counter.count(evaluation::runOnce);

		assertAll(
				() -> assertEquals(MEASURED, one, "one unchanged listing"),
				() -> assertEquals(MEASURED, three, "three unchanged listings"));
	}

	/** LJ-12: three listings without a fingerprint: the unchanged run's statements and each one's write and append. */
	@Test
	void run_threeFirstSight_onePlusWriteAndAppendEach() throws Exception {
		List<String> ids = List.of(live(), live(), live());
		evaluation.runOnce();
		for (String listingId : ids) {
			jdbc.update("delete from listing_public_fingerprints where listing_id = ?", listingId);
		}

		long statements = counter.count(evaluation::runOnce);

		assertEquals(MEASURED + 3 * PER_CHANGED, statements);
	}

	/** LJ-25: an empty set runs no statement; E05's signal for a unit without a listing with a row runs its one read. */
	@Test
	void emptySets_noStatement() {
		long delete = counter.count(() -> listings.deleteFingerprints(List.of()));
		long candidates = counter.count(() -> listings.findPublicationCandidates(List.of()));
		long signal = counter.count(() -> signals.signalUnit(ids.generateId()));

		assertAll(
				() -> assertEquals(0, delete, "the delete of no fingerprint"),
				() -> assertEquals(0, candidates, "the candidates of no listing"),
				() -> assertEquals(2, signal, "the signal of a unit without a listing with a row"));
	}

	/** A listing put live while every condition holds, as ListingPublicReadApiTestBase builds one; answers its id. */
	private String live() throws Exception {
		Drafting drafting = waitingApproval();
		putLiveOk(drafting.listingId());
		return drafting.listingId();
	}
}
