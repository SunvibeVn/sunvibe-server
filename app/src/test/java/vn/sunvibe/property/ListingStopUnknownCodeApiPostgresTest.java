package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.property.ListingPutLiveUnknownCodeApiPostgresTest.Scratch;

/**
 * An E05 reason group or an availability code listing does not know (listing-publish E06-S8 spec E06S8-D5 step 12, D10,
 * ST-23; E06S1-D9, E06S6-D4): the resume and a reinstatement to Published or Unpublished, which read E05's answer under
 * its share lock, answer 500 with the error envelope only and write nothing; a pause, an urgent unpublish, a
 * reinstatement to Paused and the controls read, which read no E05 answer, answer as without it. The scratch adapters
 * and the switch of {@link ListingPutLiveUnknownCodeApiPostgresTest}; the switch is turned on after the fixtures, right
 * before the command it tests. Needs Docker.
 */
@Import(ListingPutLiveUnknownCodeApiPostgresTest.ScratchCodes.class)
class ListingStopUnknownCodeApiPostgresTest extends ListingStopApiTestBase {

	@Override
	String phonePrefix() {
		return "0878";
	}

	@AfterEach
	void switchOff() {
		ListingPutLiveUnknownCodeApiPostgresTest.scratch = Scratch.NONE;
	}

	@Test
	void resumeOrReinstateLive_unknownCode_serverErrorNothingWritten() throws Exception {
		for (Scratch scratch : List.of(Scratch.GROUP, Scratch.AVAILABILITY)) {
			String resumed = paused().listingId();
			assertServerError(scratch, resumed, () -> resume(sale, resumed, resumptionBody(versionOf(resumed))));

			String toPublished = takenDownFrom("PUBLISHED").listingId();
			assertServerError(scratch, toPublished, () -> reinstate(reviewer, toPublished,
					reinstatementBody(versionOf(toPublished), REINSTATEMENT_NOTE)));

			String toUnpublished = takenDownFrom("UNPUBLISHED").listingId();
			assertServerError(scratch, toUnpublished, () -> reinstate(reviewer, toUnpublished,
					reinstatementBody(versionOf(toUnpublished), REINSTATEMENT_NOTE)));
		}
	}

	@Test
	void leavesReinstateToPausedAndRead_unknownCode_answerAsWithout() throws Exception {
		for (Scratch scratch : List.of(Scratch.GROUP, Scratch.AVAILABILITY)) {
			String listingId = liveListing().listingId();
			ListingPutLiveUnknownCodeApiPostgresTest.scratch = scratch;

			ok(pause(sale, listingId, pauseBody(versionOf(listingId), "OTHER", STOP_NOTE)));
			ok(takeDown(manager, listingId, takedownBody(versionOf(listingId), "COMPLAINT", TAKEDOWN_NOTE)));
			Result back = ok(reinstate(reviewer, listingId, reinstatementBody(versionOf(listingId), REINSTATEMENT_NOTE)));
			Result read = ok(stops(manager, listingId));

			assertEquals("PAUSED", back.body().path("state").asString(), scratch.name());
			assertEquals("PAUSED", read.body().path("state").asString(), scratch.name());
			ListingPutLiveUnknownCodeApiPostgresTest.scratch = Scratch.NONE;
		}
	}

	private interface Call {
		Result send() throws Exception;
	}

	private void assertServerError(Scratch scratch, String listingId, Call call) throws Exception {
		StopRows before = stopRows(listingId);
		ListingPutLiveUnknownCodeApiPostgresTest.scratch = scratch;

		Result answer = call.send();

		ListingPutLiveUnknownCodeApiPostgresTest.scratch = Scratch.NONE;
		List<String> shown = new ArrayList<>();
		answer.body().properties().forEach(property -> shown.add(property.getKey()));
		assertAll(scratch + " " + listingId,
				() -> assertEquals("500 INTERNAL_ERROR", codeOf(answer)),
				() -> assertEquals(List.of("code", "correlationId", "errors", "message"), shown.stream().sorted()
						.toList(), answer.rawBody()),
				() -> assertEquals(0, answer.body().path("errors").size(), answer.rawBody()),
				() -> assertFalse(answer.rawBody().contains("SCRATCH"), answer.rawBody()),
				() -> assertNothingWritten(before, listingId));
	}
}
