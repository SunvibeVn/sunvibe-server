package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.survey.SurveyApiTestSupport.assertError;
import static vn.sunvibe.survey.SurveyApiTestSupport.ok;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.TestPropertySource;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.ChecklistApiTestSupport.Visit;
import vn.sunvibe.survey.ChecklistReviewApiSupport.Ready;
import vn.sunvibe.survey.MediaApiTestSupport.HeldLock;
import vn.sunvibe.survey.MediaApiTestSupport.RawUpload;
import vn.sunvibe.survey.core.application.service.media.MediaSweeper;
import vn.sunvibe.survey.core.domain.policy.common.SurveyTimeRules;

/**
 * How long a survey command waits for a row that another transaction holds (SV-461), with three seconds for each wait
 * and seven for the whole here: over HTTP, the row held on another connection. The group saves of a checklist have
 * {@link SurveyChecklistSaveLockWaitApiPostgresTest}. Needs Docker.
 */
@TestPropertySource(properties = { "app.command.lock-wait=3s", "app.command.bound=7s",
		"app.survey.command.in-progress=3", "app.survey.media.starts-in-progress=3" })
@ExtendWith(OutputCaptureExtension.class)
class SurveyCommandLockWaitApiPostgresTest extends MediaApiTestBase {

	private static final String LEAD = "select id from owner_leads where id = ? for update";
	private static final byte[] PHOTO = MediaApiTestSupport.bytes(40_000, 461);

	/** The commands a person presses, each with what the log calls it and its answer when nothing is in the way. */
	private enum Pressed {
		BOOKING("survey booking", 201),
		CHANGE("survey change", 200),
		CONFIRMATION("survey confirmation", 200),
		CANCELLATION("survey cancellation", 200),
		VISIT("survey visit record", 200),
		RESUMPTION("survey resumption", 201),
		START("checklist start", 201),
		TAKEOVER("checklist takeover", 201),
		SUBMISSION("checklist submission", 200),
		DECISION("checklist decision", 200),
		REQUALIFICATION("checklist requalification", 200),
		REVISION("checklist revision", 201),
		PHOTO_REMOVAL("photo removal", 200),
		PHOTO_DESELECTION("photo deselection", 200),
		PHOTO_HOLD("photo hold", 200),
		PHOTO_RELEASE("photo hold release", 200);

		private final String logged;
		private final int done;

		Pressed(String logged, int done) {
			this.logged = logged;
			this.done = done;
		}
	}

	private record Command(String leadId, String subjectId, Callable<Result> call) {

		private Result send() throws Exception {
			return call.call();
		}
	}

	@Value("${local.server.port}")
	private int port;

	@Autowired
	private UserDomainRepository userRepository;

	@Autowired
	private BCryptPasswordEncoder passwordEncoder;

	@Autowired
	private IdGenerator<String> ulidGenerator;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private DataSource dataSource;

	@Autowired
	private MediaTestStore store;

	@Autowired
	private MediaTestSwitches switches;

	@Autowired
	private MediaSweeper sweeper;

	private SurveyApiTestSupport survey;
	private ChecklistApiTestSupport checklists;
	private MediaApiTestSupport media;
	private ChecklistReviewApiSupport review;
	private TestUser sale;
	private TestUser other;
	private TestUser leader;
	private TestUser manager;
	private TestUser admin;

	@BeforeAll
	void setUp() throws Exception {
		survey = new SurveyApiTestSupport(new AcquisitionApiTestSupport(port, userRepository, passwordEncoder,
				ulidGenerator), jdbc, "0961");
		checklists = new ChecklistApiTestSupport(survey, jdbc, ulidGenerator::generateId);
		media = new MediaApiTestSupport(checklists, jdbc);
		review = new ChecklistReviewApiSupport(checklists, media, store, jdbc);
		sale = survey.user("Wait Sale", "SALE");
		other = survey.user("Wait Other", "SALE");
		leader = survey.user("Wait Leader", "SALE_LEADER");
		manager = survey.user("Wait Manager", "SALES_MANAGER");
		admin = survey.user("Wait Admin", "ADMIN");
	}

	@BeforeEach
	void openIntake() {
		MediaIntakeFixture.open(jdbc);
		switches.submission(true);
	}

	@AfterAll
	void tearDown() {
		MediaIntakeFixture.reset(jdbc);
		store.reset();
		switches.reset();
		survey.cleanUp();
	}

	// ==================== the commands a person presses ====================

	@ParameterizedTest
	@EnumSource
	void pressed_rowHeldByAnotherTransaction_isToldSo_storesNothing_andIsDoneLater(Pressed pressed, CapturedOutput output)
			throws Exception {
		Command command = command(pressed);
		String before = storedRows();
		int logged = output.getAll().length();

		try (HeldLock held = hold(LEAD, command.leadId())) {
			long start = System.nanoTime();
			Result refused = command.send();
			long millis = Duration.ofNanos(System.nanoTime() - start).toMillis();

			assertChangeInProgress(refused);
			// The lower bound only shows that the wait was real and not refused at once; the database measures the limit
			// with its own clock, so it stays half a second under it
			assertTrue(millis >= 2_500 && millis < 6_800, "ended after " + millis + " ms");
			assertEquals(before, storedRows());
		}

		assertOneWarning(output.getAll().substring(logged), pressed.logged, command);
		Result again = command.send();
		assertEquals(pressed.done, again.status(), again.rawBody());
	}

	// ==================== several at the same time ====================

	/** SV-473: every command a person presses counts, so none of them can take a connection for each request sent. */
	@ParameterizedTest
	@EnumSource
	void pressed_fourthInProgressOfOnePerson_isRefusedAtOnce(Pressed pressed) throws Exception {
		Command command = command(pressed);
		List<CompletableFuture<Result>> sent;

		try (HeldLock held = hold(LEAD, command.leadId())) {
			long start = System.nanoTime();
			sent = IntStream.range(0, 4).mapToObj(n -> sent(command.call())).toList();
			Result first = (Result) CompletableFuture.anyOf(sent.toArray(CompletableFuture[]::new))
					.get(20, TimeUnit.SECONDS);
			long millis = Duration.ofNanos(System.nanoTime() - start).toMillis();

			assertTooManyAtOnce(first);
			assertTrue(millis < 2_500, "refused after " + millis + " ms, so it waited for the row");
		}
		int refused = 0;
		for (CompletableFuture<Result> one : sent) {
			refused += one.get(20, TimeUnit.SECONDS).status() == 429 ? 1 : 0;
		}
		assertEquals(1, refused);
	}

	/** One limit for all of them together; what another person does and what the same person reads have no part in it. */
	@Test
	void pressed_differentCommandsOfOnePerson_shareTheLimit_andNobodyElseNoticesIt() throws Exception {
		List<Command> waiting = List.of(command(Pressed.BOOKING), command(Pressed.VISIT), command(Pressed.PHOTO_REMOVAL));
		Command fourth = command(Pressed.START);
		Visit ofOther = checklists.visited(leader, other);
		List<CompletableFuture<Result>> sent = new ArrayList<>();

		try (HeldLock first = hold(LEAD, waiting.get(0).leadId());
				HeldLock second = hold(LEAD, waiting.get(1).leadId());
				HeldLock third = hold(LEAD, waiting.get(2).leadId())) {
			waiting.forEach(command -> sent.add(sent(command.call())));
			third.awaitBlocked(3);

			assertTooManyAtOnce(fourth.send());
			assertEquals(201, checklists.start(other, ofOther.appointmentId(), null).status());
			ok(checklists.api().get(sale, SurveyApiTestSupport.LEADS + "/" + fourth.leadId() + "/survey"));
		}
		for (CompletableFuture<Result> one : sent) {
			one.get(20, TimeUnit.SECONDS);
		}
		assertEquals(201, fourth.send().status(), "the three have ended, whatever their answers");
	}

	/** Thirty requests of one person at a held lead, more than there are connections: the others still get theirs. */
	@Test
	void pressed_manyAtOnceOfOnePerson_leaveTheConnectionsToTheOthers() throws Exception {
		Command command = command(Pressed.CONFIRMATION);
		List<CompletableFuture<Result>> sent;

		try (HeldLock held = hold(LEAD, command.leadId())) {
			sent = IntStream.range(0, 30).mapToObj(n -> sent(command.call())).toList();
			// The test does not ask the database whether they wait: that would need a connection too
			LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1_000));
			long start = System.nanoTime();
			ok(checklists.api().get(leader, SurveyApiTestSupport.LEADS + "/" + command.leadId() + "/survey"));
			long millis = Duration.ofNanos(System.nanoTime() - start).toMillis();

			assertTrue(millis < 1_000, "the read of another person took " + millis + " ms");
		}
		for (CompletableFuture<Result> one : sent) {
			one.get(60, TimeUnit.SECONDS);
		}
	}

	/** No wait reaches its own limit, and one statement waits for each of the photos. */
	@Test
	void submission_rowsHeldInTurn_endsWithinItsBound(CapturedOutput output) throws Exception {
		Ready ready = review.ready(leader, sale);
		long version = review.version(ready.checklistId());
		List<String> photos = ready.photos().stream().sorted().toList();
		String before = storedRows();
		int logged = output.getAll().length();

		try (HeldLock lead = hold(LEAD, ready.leadId());
				HeldLock first = hold("select id from survey_media where id = ? for update", photos.get(0));
				HeldLock second = hold("select id from survey_media where id = ? for update", photos.get(1));
				HeldLock third = hold("select id from survey_media where id = ? for update", photos.get(2));
				HeldLock fourth = hold("select id from survey_media where id = ? for update", photos.get(3))) {
			long start = System.nanoTime();
			CompletableFuture<Result> sent = sent(() -> review.submit(sale, ready.checklistId(), version));
			// Taken when the answer comes, which may be before the last row is let go
			CompletableFuture<Long> ended = sent.thenApply(answer -> System.nanoTime());
			releaseAt(start, 1_500, lead);
			releaseAt(start, 3_000, first);
			releaseAt(start, 4_500, second);
			releaseAt(start, 6_000, third);
			Result refused = sent.get(20, TimeUnit.SECONDS);
			long millis = Duration.ofNanos(ended.get(20, TimeUnit.SECONDS) - start).toMillis();

			assertChangeInProgress(refused);
			// As above: half a second under the earliest end, which is the bound without its rounded last second, and longer
			// than one wait may last
			assertTrue(millis >= 5_500 && millis < 9_000, "ended after " + millis + " ms");
			assertEquals(before, storedRows());
		}
		assertTrue(output.getAll().substring(logged).contains("A checklist submission was refused: it did not end in time"),
				"the bound ended it, not the wait for the last row");

		assertEquals(200, review.submit(sale, ready.checklistId(), version).status());
	}

	/** A statement that somebody cancels is not a wait that ended. */
	@Test
	void start_cancelledByAnother_keepsItsAnswer() throws Exception {
		Command start = command(Pressed.START);

		try (HeldLock held = hold(LEAD, start.leadId())) {
			CompletableFuture<Result> sent = sent(start.call());
			held.awaitBlocked(1);
			cancelTheOneThatWaits();

			assertError(sent.get(20, TimeUnit.SECONDS), 500, "INTERNAL_ERROR", null);
		}
	}

	// ==================== nothing was stored is said only when it is certain ====================

	/** The answer is read after the commit: the limits are over by then, whatever holds it up. */
	@ParameterizedTest
	@EnumSource(names = { "DECISION", "REQUALIFICATION" })
	void answerAfterTheCommit_heldForLongerThanACommandMayTake_isGiven(Pressed pressed) throws Exception {
		Command command = command(pressed);

		try (HeldLock held = holdTheAnswer()) {
			CompletableFuture<Result> sent = sent(command.call());
			awaitStored(pressed, command);
			held.awaitBlocked(1);
			LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(8_500));
			assertFalse(sent.isDone(), "the answer has no limit");
			held.connection().rollback();

			assertEquals(200, sent.get(20, TimeUnit.SECONDS).status());
		}
	}

	@ParameterizedTest
	@EnumSource(names = { "DECISION", "REQUALIFICATION" })
	void answerAfterTheCommit_thatFails_doesNotSayThatNothingWasStored(Pressed pressed) throws Exception {
		Command command = command(pressed);

		try (HeldLock held = holdTheAnswer()) {
			CompletableFuture<Result> sent = sent(command.call());
			awaitStored(pressed, command);
			held.awaitBlocked(1);
			LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(7_500));
			cancelTheOneThatWaits();

			assertError(sent.get(20, TimeUnit.SECONDS), 500, "INTERNAL_ERROR", null);
		}
		assertEquals(1, storedOf(pressed, command));
	}

	/** The commit itself fails, with the very state of a lock wait that ended. */
	@ParameterizedTest
	@EnumSource(names = { "DECISION", "REQUALIFICATION", "START" })
	void commitThatFails_doesNotSayThatNothingWasStored(Pressed pressed) throws Exception {
		Command command = command(pressed);
		String table = table(pressed);
		jdbc.execute("create function refuse_commit() returns trigger language plpgsql as $$ begin"
				+ " raise exception 'refused' using errcode = '55P03'; end $$");
		jdbc.execute("create constraint trigger refuse_commit after insert on " + table
				+ " deferrable initially deferred for each row execute function refuse_commit()");
		try {
			assertError(command.send(), 500, "INTERNAL_ERROR", null);
		} finally {
			jdbc.execute("drop trigger refuse_commit on " + table);
			jdbc.execute("drop function refuse_commit()");
		}
	}

	// ==================== the photo upload ====================

	@Test
	void photoRecord_rowHeld_isAnsweredAsABusyServer_andIsStoredLater() throws Exception {
		Visit visit = checklists.visited(leader, sale);
		String checklistId = checklists.started(sale, visit.appointmentId());
		Map<String, Object> body = MediaApiTestSupport.exterior(MediaApiTestSupport.sha("held record"));
		String before = storedRows();

		try (HeldLock held = hold(LEAD, visit.leadId())) {
			assertBusy(media.create(sale, checklistId, body));
			assertEquals(before, storedRows());
		}

		assertEquals(201, media.create(sale, checklistId, body).status());
	}

	@Test
	void photoContent_rowHeldBeforeTheBodyIsRead_isAnsweredAsABusyServer_andIsStoredLater() throws Exception {
		Visit visit = checklists.visited(leader, sale);
		String photo = media.created(sale, checklists.started(sale, visit.appointmentId()), PHOTO);

		try (HeldLock held = hold(LEAD, visit.leadId())) {
			assertBusy(media.put(sale, photo, PHOTO));
		}
		try (HeldLock held = MediaApiTestSupport.holdUserLock(dataSource, jdbc, sale.userId())) {
			assertBusy(media.put(sale, photo, PHOTO));
		}

		assertEquals("AWAITING_CONTENT", media.row(photo).get("status"));
		assertEquals(0, objects(photo));
		assertEquals(202, media.put(sale, photo, PHOTO).status());
	}

	/** One limit for the records and the starts of uploads of one person; what is refused waited for nothing. */
	@Test
	void photoStart_fourthInProgressOfOnePerson_isRefusedAtOnce_andIsTakenLater() throws Exception {
		Visit visit = checklists.visited(leader, sale);
		String checklistId = checklists.started(sale, visit.appointmentId());
		String photo = media.created(sale, checklistId, PHOTO);
		Map<String, Object> fourth = MediaApiTestSupport.exterior(MediaApiTestSupport.sha("start 3"));
		List<CompletableFuture<Result>> sent = new ArrayList<>();

		// The records wait for this lock after they have the lead, the upload after the checks of its caller
		try (HeldLock held = MediaApiTestSupport.holdUserLock(dataSource, jdbc, sale.userId())) {
			for (int n = 1; n <= 2; n++) {
				Map<String, Object> body = MediaApiTestSupport.exterior(MediaApiTestSupport.sha("start " + n));
				sent.add(sent(() -> media.create(sale, checklistId, body)));
			}
			sent.add(sent(() -> media.put(sale, photo, PHOTO)));
			held.awaitBlocked(3);

			long start = System.nanoTime();
			assertBusy(media.create(sale, checklistId, fourth));
			assertBusy(media.put(sale, photo, PHOTO));
			long millis = Duration.ofNanos(System.nanoTime() - start).toMillis();

			assertTrue(millis < 1_500, "refused after " + millis + " ms, so it waited for the lock");
		}
		assertEquals(List.of(201, 201, 202), List.of(sent.get(0).get(20, TimeUnit.SECONDS).status(),
				sent.get(1).get(20, TimeUnit.SECONDS).status(), sent.get(2).get(20, TimeUnit.SECONDS).status()));
		assertEquals(201, media.create(sale, checklistId, fourth).status(), "the three have ended");
	}

	/** Thirty records of one person at a held lead, more than there are connections: the others still get theirs. */
	@Test
	void photoRecord_manyAtOnceOfOnePerson_leaveTheConnectionsToTheOthers() throws Exception {
		Visit visit = checklists.visited(leader, sale);
		String checklistId = checklists.started(sale, visit.appointmentId());
		List<CompletableFuture<Result>> sent;

		try (HeldLock held = hold(LEAD, visit.leadId())) {
			sent = IntStream.range(0, 30).mapToObj(n -> sent(() -> media.create(sale, checklistId,
					MediaApiTestSupport.exterior(MediaApiTestSupport.sha("many " + n))))).toList();
			LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1_000));
			long start = System.nanoTime();
			ok(checklists.api().get(leader, SurveyApiTestSupport.LEADS + "/" + visit.leadId() + "/survey"));
			long millis = Duration.ofNanos(System.nanoTime() - start).toMillis();

			assertTrue(millis < 1_000, "the read of another person took " + millis + " ms");
		}
		for (CompletableFuture<Result> one : sent) {
			one.get(60, TimeUnit.SECONDS);
		}
	}

	/** The file was received and stored already: its copy goes, and the same file is stored once when it comes again. */
	@Test
	void photoContent_rowHeldAtTheCommit_dropsTheFile_andTakesItAgain() throws Exception {
		Visit visit = checklists.visited(leader, sale);
		String photo = media.created(sale, checklists.started(sale, visit.appointmentId()), PHOTO);

		try (RawUpload upload = claimed(photo); HeldLock held = hold(LEAD, visit.leadId())) {
			String attempt = (String) media.row(photo).get("receive_key");
			sendTheRest(upload);
			held.awaitBlocked(1);
			assertTrue(MediaApiTestSupport.objectExists(Bucket.QUARANTINE, attempt), "the file is stored by now");

			assertBusy(upload);

			assertFalse(MediaApiTestSupport.objectExists(Bucket.QUARANTINE, attempt));
			assertEquals("AWAITING_CONTENT", media.row(photo).get("status"));
			assertNull(media.row(photo).get("receive_token"));
		}

		assertEquals(202, media.put(sale, photo, PHOTO).status());
		assertStoredOnce(visit, photo);
	}

	/** The claim cannot be given back either: the photo stays as it is until the sweep, which takes 15 minutes. */
	@Test
	void photoContent_claimNotGivenBack_isRepairedByTheSweep(CapturedOutput output) throws Exception {
		Visit visit = checklists.visited(leader, sale);
		String checklistId = checklists.started(sale, visit.appointmentId());
		String photo = media.created(sale, checklistId, PHOTO);
		String attempt;
		int logged = output.getAll().length();

		try (RawUpload upload = claimed(photo); HeldLock held = MediaApiTestSupport.holdSet(dataSource, jdbc, checklistId)) {
			attempt = (String) media.row(photo).get("receive_key");
			sendTheRest(upload);
			assertBusy(upload);
		}

		String lines = output.getAll().substring(logged);
		assertTrue(lines.contains("A photo claim release was refused"), "the refusal is in the log");
		assertFalse(lines.contains("Could not release the upload claim"), "a wait that ended is no fault");
		assertEquals("RECEIVING", media.row(photo).get("status"));
		assertFalse(MediaApiTestSupport.objectExists(Bucket.QUARANTINE, attempt));
		assertError(media.put(sale, photo, PHOTO), 409, "MEDIA_UPLOAD_IN_PROGRESS", null);

		jdbc.update("update survey_media set created_at = ?, receive_started_at = ? where id = ?",
				MediaApiTestSupport.ts(Instant.now().minus(Duration.ofMinutes(20))),
				MediaApiTestSupport.ts(Instant.now().minus(Duration.ofMinutes(16))), photo);
		sweeper.sweep();
		MediaIntakeFixture.open(jdbc);

		assertEquals("AWAITING_CONTENT", media.row(photo).get("status"));
		assertEquals(202, media.put(sale, photo, PHOTO).status());
		assertStoredOnce(visit, photo);
	}

	private RawUpload claimed(String photo) throws Exception {
		RawUpload upload = media.openUpload(sale, photo, PHOTO.length, MediaApiTestSupport.digest(PHOTO));
		upload.send(Arrays.copyOf(PHOTO, 1_000));
		await("the photo is not claimed", () -> "RECEIVING".equals(media.row(photo).get("status")));
		return upload;
	}

	private static void sendTheRest(RawUpload upload) throws Exception {
		upload.send(Arrays.copyOfRange(PHOTO, 1_000, PHOTO.length));
	}

	private void assertStoredOnce(Visit visit, String photo) {
		assertEquals("PROCESSING", media.row(photo).get("status"));
		assertEquals(1, objects(photo));
		assertEquals(1, media.jobs(photo).size());
		assertEquals(1, checklists.activities(visit.leadId(), "CHECKLIST_MEDIA_ADDED").size());
	}

	private int objects(String photo) {
		return store.list(Bucket.QUARANTINE, "quarantine/" + photo + "/", null, 10).objects().size();
	}

	private static void assertBusy(Result refused) {
		assertError(refused, 503, "MEDIA_SERVER_BUSY", null);
		assertEquals("2", refused.header("Retry-After"));
	}

	private static void assertBusy(RawUpload upload) throws Exception {
		Map<String, String> answer = upload.answer(20_000);
		assertEquals("503", answer.get(":status"), answer.toString());
		assertEquals("2", answer.get("retry-after"));
		assertTrue(upload.answerBody(1_000).contains("MEDIA_SERVER_BUSY"));
	}

	// ==================== the requests ====================

	private Command command(Pressed pressed) throws Exception {
		return switch (pressed) {
			case BOOKING -> {
				String lead = survey.lead(leader, sale, "CONTACTED");
				Map<String, Object> body = survey.booking(lead, SurveyApiTestSupport.startIn(24));
				yield new Command(lead, lead, () -> survey.book(sale, lead, body));
			}
			case CHANGE -> appointment("changes", false, body -> {
				body.put("reason", "The owner asked for a later time");
				body.put("startAt", SurveyApiTestSupport.startIn(27).toString());
				body.put("durationMinutes", 60);
				body.put("accessNote", null);
				body.put("onSiteContactName", null);
				body.put("onSiteContactRole", null);
			});
			case CONFIRMATION -> appointment("confirmation", false, body -> {
				body.put("confirmed", true);
				body.put("note", "Called");
			});
			case CANCELLATION -> appointment("cancellation", false, body -> {
				body.put("cancelReason", "OTHER");
				body.put("description", "The owner is busy");
			});
			case VISIT -> appointment("visit", true, body -> {
				body.put("note", "Met the owner");
				body.put("performedByUserId", sale.userId());
			});
			case RESUMPTION -> {
				String lead = checklists.visited(leader, sale).leadId();
				ok(post(leader, SurveyApiTestSupport.LEADS + "/" + lead + "/status-changes", body(
						"toStatus", "ON_HOLD", "expectedVersion", survey.version(lead), "note", "The owner is abroad")));
				yield post(lead, lead, sale, SurveyApiTestSupport.LEADS + "/" + lead + "/survey-resumptions", body(
						"expectedLeadVersion", survey.version(lead), "reason", "The owner is back",
						"basis", ChecklistApiTestSupport.basis(LocalDate.now(SurveyTimeRules.ZONE), "The owner called")));
			}
			case START -> {
				Visit visit = checklists.visited(leader, sale);
				yield new Command(visit.leadId(), visit.appointmentId(),
						() -> checklists.start(sale, visit.appointmentId(), null));
			}
			case TAKEOVER -> {
				Visit visit = checklists.visited(leader, sale);
				String id = checklists.started(sale, visit.appointmentId());
				checklists.reassign(leader, visit.leadId(), other);
				long version = checklists.checklistVersion(id);
				yield new Command(visit.leadId(), id, () -> checklists.takeOver(other, id, version, "New assignee",
						visit.arrivalDate(), "The leader handed it over"));
			}
			case SUBMISSION -> {
				Ready ready = review.ready(leader, sale);
				long version = review.version(ready.checklistId());
				yield new Command(ready.leadId(), ready.checklistId(),
						() -> review.submit(sale, ready.checklistId(), version));
			}
			case DECISION -> {
				Ready ready = submitted();
				yield checklist(ready, leader, "decision", body("expectedVersion", review.version(ready.checklistId()),
						"outcome", "PASSED", "rejectedEvidence", List.of()));
			}
			case REQUALIFICATION -> {
				Ready ready = submitted();
				review.passed(leader, ready.checklistId());
				yield checklist(ready, manager, "requalification", body(
						"expectedVersion", review.version(ready.checklistId()), "reasonKind", "WRONG_ASSET",
						"reason", "Another house", "eventSource", "A neighbour", "scope", "The whole house",
						"basisDate", LocalDate.now(SurveyTimeRules.ZONE).toString()));
			}
			case REVISION -> {
				Ready ready = submitted();
				review.needsChanges(leader, ready.checklistId(), "DOCUMENTS_ONLY");
				yield checklist(ready, sale, "revisions", body("intake", null));
			}
			case PHOTO_REMOVAL -> {
				Ready ready = review.ready(leader, sale);
				String photo = ready.photos().get(0);
				yield new Command(ready.leadId(), photo, () -> media.remove(sale, photo, null));
			}
			case PHOTO_DESELECTION -> {
				Command revision = command(Pressed.REVISION);
				String next = revision.send().body().path("checklist").path("id").asString();
				String photo = jdbc.queryForList("select media_id from survey_checklist_media_selections"
						+ " where checklist_id = ?", String.class, next).get(0);
				yield post(revision.leadId(), photo, sale, ChecklistApiTestSupport.CHECKLISTS + "/" + next + "/media/"
						+ photo + "/deselection", body("correction", null));
			}
			case PHOTO_HOLD -> {
				Ready ready = review.ready(leader, sale);
				yield photo(ready, "hold", body("reason", "SECURITY_INCIDENT"));
			}
			case PHOTO_RELEASE -> {
				Ready ready = review.ready(leader, sale);
				ok(photo(ready, "hold", body("reason", "SECURITY_INCIDENT")).send());
				yield photo(ready, "hold-release", Map.of());
			}
		};
	}

	private Command appointment(String action, boolean past, Consumer<Map<String, Object>> values) throws Exception {
		String lead = survey.lead(leader, sale, "CONTACTED");
		Instant start = SurveyApiTestSupport.startIn(24);
		String id = survey.booked(sale, lead, start);
		Map<String, Object> body = new LinkedHashMap<>();
		if (past) {
			survey.shiftBack(id, Duration.ofDays(2));
			body.put("arrivedAt", start.minus(Duration.ofDays(2)).toString());
		}
		body.put("expectedLeadVersion", survey.version(lead));
		body.put("expectedAppointmentVersion", survey.appointmentVersion(id));
		if ("changes".equals(action)) {
			Map<String, Object> place = jdbc.queryForMap("select address_detail, province_code, ward_code, latitude,"
					+ " longitude from owner_leads where id = ?", lead);
			body.put("meetingLocation", body("addressText", place.get("address_detail"), "provinceCode",
					place.get("province_code"), "wardCode", place.get("ward_code"), "latitude", place.get("latitude"),
					"longitude", place.get("longitude")));
		}
		values.accept(body);
		return post(lead, id, sale, SurveyApiTestSupport.APPOINTMENTS + "/" + id + "/" + action, body);
	}

	private Ready submitted() throws Exception {
		Ready ready = review.ready(leader, sale);
		review.submitted(sale, ready.checklistId());
		return ready;
	}

	private Command checklist(Ready ready, TestUser caller, String action, Map<String, Object> body) {
		return post(ready.leadId(), ready.checklistId(), caller, ChecklistApiTestSupport.CHECKLISTS + "/"
				+ ready.checklistId() + "/" + action, body);
	}

	private Command photo(Ready ready, String action, Map<String, Object> body) {
		String photo = ready.photos().get(0);
		return post(ready.leadId(), photo, admin, MediaApiTestSupport.MEDIA + "/" + photo + "/" + action, body);
	}

	private Command post(String leadId, String subjectId, TestUser caller, String path, Map<String, Object> body) {
		return new Command(leadId, subjectId, () -> post(caller, path, body));
	}

	private Result post(TestUser caller, String path, Map<String, Object> body) throws Exception {
		return checklists.api().post(caller, path, body);
	}

	private static Map<String, Object> body(Object... namesAndValues) {
		Map<String, Object> body = new LinkedHashMap<>();
		for (int i = 0; i < namesAndValues.length; i += 2) {
			body.put((String) namesAndValues[i], namesAndValues[i + 1]);
		}
		return body;
	}

	// ==================== the held rows ====================

	private HeldLock hold(String sql, String id) throws SQLException {
		Connection connection = dataSource.getConnection();
		connection.setAutoCommit(false);
		try (PreparedStatement lock = connection.prepareStatement(sql)) {
			lock.setString(1, id);
			assertTrue(lock.executeQuery().next(), "there is no row to hold");
		}
		return new HeldLock(connection, jdbc);
	}

	/** The sets of photos are read by the answer of a decision and of a requalification, and by neither transaction. */
	private HeldLock holdTheAnswer() throws SQLException {
		Connection connection = dataSource.getConnection();
		connection.setAutoCommit(false);
		try (Statement lock = connection.createStatement()) {
			lock.execute("lock table survey_media_sets in access exclusive mode");
		}
		return new HeldLock(connection, jdbc);
	}

	private static void releaseAt(long start, long millis, HeldLock held) throws SQLException {
		long end = start + TimeUnit.MILLISECONDS.toNanos(millis);
		while (System.nanoTime() < end) {
			LockSupport.parkNanos(end - System.nanoTime());
		}
		held.connection().rollback();
	}

	private void cancelTheOneThatWaits() {
		jdbc.queryForList("select pg_cancel_backend(pid) from pg_stat_activity where wait_event_type = 'Lock'"
				+ " and datname = current_database()");
	}

	private static CompletableFuture<Result> sent(Callable<Result> call) {
		return CompletableFuture.supplyAsync(() -> {
			try {
				return call.call();
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		}, task -> Thread.ofVirtual().start(task));
	}

	private static void await(String otherwise, Callable<Boolean> condition) throws Exception {
		long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
		while (!condition.call()) {
			assertTrue(System.nanoTime() < end, otherwise);
			LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
		}
	}

	// ==================== what is stored ====================

	private static String table(Pressed pressed) {
		return switch (pressed) {
			case DECISION -> "survey_checklist_decisions";
			case REQUALIFICATION -> "survey_checklist_requalifications";
			case START -> "survey_checklists";
			default -> throw new IllegalArgumentException(pressed.name());
		};
	}

	private int storedOf(Pressed pressed, Command command) {
		return checklists.rows("select count(*) from " + table(pressed) + " where checklist_id = ?", command.subjectId());
	}

	private void awaitStored(Pressed pressed, Command command) throws Exception {
		await("the command is not committed", () -> storedOf(pressed, command) == 1);
	}

	/** Every row of the survey and of the leads, except the places of the uploads in progress. */
	private String storedRows() {
		StringBuilder all = new StringBuilder();
		for (String table : jdbc.queryForList("select table_name from information_schema.tables where table_schema ="
				+ " current_schema() and (table_name like 'survey\\_%' or table_name like 'owner\\_lead%')"
				+ " and table_name <> 'survey_media_body_slots' order by table_name", String.class)) {
			all.append(table).append('=').append(jdbc.queryForObject("select md5(coalesce(string_agg(r::text, '' order by"
					+ " r::text), '')) from " + table + " r", String.class)).append('\n');
		}
		return all.toString();
	}

	private static void assertChangeInProgress(Result refused) {
		assertError(refused, 503, "CHANGE_IN_PROGRESS", null);
		assertEquals("2", refused.header("Retry-After"));
		assertEquals("Somebody is changing this right now. Nothing was stored. Try again.",
				refused.body().path("message").asString());
	}

	private static void assertTooManyAtOnce(Result refused) {
		assertError(refused, 429, "RATE_LIMITED", null);
		assertEquals(0, refused.body().path("errors").size());
		assertEquals("2", refused.header("Retry-After"));
	}

	/** One line for operations, which tells this 503 from a fault; no value of the request. */
	private void assertOneWarning(String output, String logged, Command command) {
		assertFalse(output.contains("Caused by:"), "no stack trace");
		List<String> lines = output.lines().filter(line -> line.contains("WARN") || line.contains("ERROR")).toList();
		assertEquals(1, lines.stream().filter(line -> line.contains("A " + logged + " was refused: a row it needs was held"
				+ " for too long")).count(), lines.toString());
		for (String line : lines) {
			assertFalse(line.contains(command.leadId()) || line.contains(command.subjectId())
					|| line.contains(sale.userId()), line);
		}
	}
}
