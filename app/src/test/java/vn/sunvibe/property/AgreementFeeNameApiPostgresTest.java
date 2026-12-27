package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingRightView;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperActivationStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.RecordingStatement;

/**
 * The refusal of an old English fee name over HTTP on PostgreSQL (brokerage-agreement BR-8, BR-11, E-16, D9-20; E05-S9b
 * spec S9b-D11; FN-3, FN-5 to FN-7): at the lock and at the activation, until the Sale writes the name in Vietnamese;
 * nothing changes on a version already in effect. A version locked before the check existed gets its English name by
 * SQL. Needs Docker.
 */
@ExtendWith(OutputCaptureExtension.class)
class AgreementFeeNameApiPostgresTest extends AgreementStopApiTestBase {

	private static final String CODE = "AGREEMENT_FEE_NAME_NOT_ALLOWED";

	@Override
	String phonePrefix() {
		return "0813";
	}

	/** FN-3, FN-7: the second fee's name is refused at the lock, unquoted, nothing written; renamed, the draft locks. */
	@Test
	void send_englishFeeName_refusedThenRenamedLocks(CapturedOutput output) throws Exception {
		LocalDate start = today().plusDays(10);
		LocalDate end = today().plusMonths(6);
		Chain chain = drafted(start, end);
		String id = chain.agreementId();
		int mark = output.getOut().length();
		saveFees(id, start, end, "Điện", "Water");
		WriteSnapshot before = snapshot(id);
		Map<String, Object> version = versionRow(id, 1);

		Result refused = submit(id);

		assertFeeNameRefused(refused, 1);
		assertUnquoted("Water", refused, output, mark);
		assertNothingWritten(before);
		assertEquals(version, versionRow(id, 1));

		saveFees(id, start, end, "Điện", "Nước");
		send(id);
		assertEquals("AWAITING_OWNER", versionStatus(id, 1));
		assertEquals(List.of("Điện", "Nước"), feeNames(id, 1));
	}

	/**
	 * FN-5, FN-7: a version locked with an English name is still recorded on paper, and then not activated: the same
	 * refusal, unquoted, nothing written.
	 */
	@Test
	void activate_paperBasisEnglishFeeName_refusedNothingWritten(CapturedOutput output) throws Exception {
		Chain chain = sent(today(), today().plusMonths(6));
		String id = chain.agreementId();
		int mark = output.getOut().length();
		renameFee(id, 1, 2, "Water");
		Result recorded = recordPaper(id);
		assertEquals(204, recorded.status(), recorded.rawBody());
		assertEquals("OWNER_CONFIRMED", versionStatus(id, 1));
		WriteSnapshot before = snapshot(id);
		Map<String, Object> version = versionRow(id, 1);

		Result refused = activateOnPaper(id);

		assertFeeNameRefused(refused, 1);
		assertUnquoted("Water", refused, output, mark);
		assertNothingWritten(before);
		assertEquals(version, versionRow(id, 1));
	}

	/**
	 * FN-6 (D9-20): a version in effect with an English name keeps its right and its photo answer, and the photo
	 * withdrawal and then the termination work on it; the name stays as it was signed.
	 */
	@Test
	void inEffect_englishFeeName_answerWithdrawalAndTerminationWork() throws Exception {
		Chain chain = inEffect();
		String id = chain.agreementId();
		renameFee(id, 1, 1, "Electricity");

		AdvertisingRightView answer = answer(chain);
		assertTrue(answer.allowed(), answer.toString());
		assertTrue(answer.interiorPhotos(), answer.toString());

		Result withdrawn = api.post(sale, AGREEMENTS + "/" + id + "/photo-consent-withdrawals", Map.of("type", "INTERIOR",
				"reportedOn", today().toString(), "channel", "PHONE_CALL", "source", "The owner called."));
		assertEquals(204, withdrawn.status(), withdrawn.rawBody());
		assertFalse(answer(chain).interiorPhotos());

		Result terminated = terminate(sale, id, ownerWithdrew());
		assertEquals(204, terminated.status(), terminated.rawBody());
		assertEquals("TERMINATED", status(id));
		assertEquals(List.of("Electricity", "Nước"), feeNames(id, 1));
	}

	/**
	 * E-16: a draft opened after the owner's rejection copies the English name of the version before it; it is refused at
	 * its own lock until the Sale writes the name in Vietnamese.
	 */
	@Test
	void newDraft_copiedEnglishFeeName_refusedUntilRenamed() throws Exception {
		LocalDate start = today().plusDays(10);
		LocalDate end = today().plusMonths(6);
		Chain chain = sent(start, end);
		String id = chain.agreementId();
		renameFee(id, 1, 1, "Electricity");
		Result rejected = reject(chain.owner(), id, 1);
		assertEquals(204, rejected.status(), rejected.rawBody());
		Result opened = openDraft(id, rowVersion(id));
		assertEquals(204, opened.status(), opened.rawBody());
		assertEquals(List.of("Electricity", "Nước"), feeNames(id, 2));
		WriteSnapshot before = snapshot(id);

		assertFeeNameRefused(submit(id), 0);
		assertNothingWritten(before);
		assertEquals("DRAFT", versionStatus(id, 2));

		saveFees(id, start, end, "Điện", "Nước");
		send(id);
		assertEquals("AWAITING_OWNER", versionStatus(id, 2));
		assertEquals(List.of("Electricity", "Nước"), feeNames(id, 1));
	}

	// ==================== HTTP ====================

	/** Saves the complete draft with these two fee names; the answer must be 204, whatever the names (E-16, FN-4). */
	@SuppressWarnings("unchecked") // the complete body's terms are a map
	private void saveFees(String agreementId, LocalDate start, LocalDate end, String first, String second)
			throws Exception {
		Map<String, Object> body = AgreementFeePolicyApiPostgresTest.complete(rowVersion(agreementId));
		body.put("startDate", start.toString());
		body.put("endDate", end.toString());
		((Map<String, Object>) body.get("terms")).put("mandatoryFees", new ArrayList<>(List.of(
				AgreementDraftApiPostgresTest.fee(first, "AMOUNT", 3_500L, "VND", "PER_KWH"),
				AgreementDraftApiPostgresTest.fee(second, "PROVIDER_TARIFF", null, null, null))));
		Result answer = api.put(sale, AGREEMENTS + "/" + agreementId + "/draft", body);
		assertEquals(204, answer.status(), answer.rawBody());
	}

	private Result submit(String agreementId) throws Exception {
		return api.post(sale, AGREEMENTS + "/" + agreementId + "/draft/submission",
				Map.of("expectedDataVersion", rowVersion(agreementId)));
	}

	/** The Sale records the signed contract of version 1 (E05-S11 spec 4.1). */
	private Result recordPaper(String agreementId) throws Exception {
		Map<String, Object> document = new LinkedHashMap<>();
		document.put("type", "CONTRACT");
		document.put("number", "HDMG-2026/031");
		document.put("signedOn", today().toString());
		document.put("ownerSignatoryName", "Tran Thi B");
		document.put("sunvibeSignatoryName", "Nguyen Van A");
		document.put("sunvibeSignatoryTitle", "Director");
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("statementVersion", RecordingStatement.VERSION);
		body.put("document", document);
		body.put("versions", List.of(Map.of("agreementId", agreementId, "versionNo", 1, "expectedDataVersion",
				rowVersion(agreementId))));
		return api.post(sale, AGREEMENTS + "/paper-records", body);
	}

	/** The manager activates version 1 on its paper basis, having called the owner just now (E05-S11 spec 4.3). */
	private Result activateOnPaper(String agreementId) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("expectedDataVersion", rowVersion(agreementId));
		body.put("versionNo", 1);
		body.put("statementVersion", PaperActivationStatement.VERSION);
		body.put("ownerCalledAt", Instant.now().toString());
		return api.post(manager, AGREEMENTS + "/" + agreementId + "/activation", body);
	}

	// ==================== rows and answers ====================

	/** Gives a stored version's fee this name, as a version locked before the check existed holds it. */
	private void renameFee(String agreementId, int versionNo, int feeNo, String name) {
		assertEquals(1, jdbc.update("update brokerage_agreement_version_fees set name = ? where fee_no = ? and version_id ="
				+ " (select id from brokerage_agreement_versions where agreement_id = ? and version_no = ?)", name, feeNo,
				agreementId, versionNo));
	}

	private List<String> feeNames(String agreementId, int versionNo) {
		return jdbc.queryForList("select f.name from brokerage_agreement_version_fees f join brokerage_agreement_versions v"
				+ " on v.id = f.version_id where v.agreement_id = ? and v.version_no = ? order by f.fee_no", String.class,
				agreementId, versionNo);
	}

	/** 409 with its fixed message and the one entry of the fee at this position, counted from 0. */
	private static void assertFeeNameRefused(Result answer, int position) {
		assertCode(409, CODE, answer);
		assertEquals("A mandatory fee name is one of the old English prefill names.",
				answer.body().path("message").asString(), answer.rawBody());
		assertEquals("[{\"field\":\"terms.mandatoryFees[" + position + "].name\",\"message\":\"Write this fee name in"
				+ " Vietnamese.\"}]", answer.body().path("errors").toString(), answer.rawBody());
	}

	/** Neither the answer nor what was logged since the mark holds the name. */
	private static void assertUnquoted(String name, Result answer, CapturedOutput output, int mark) {
		assertFalse(answer.rawBody().contains(name), answer.rawBody());
		assertFalse(output.getOut().substring(mark).contains(name), name + " in the output");
	}
}
