package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.ChecklistApiTestSupport.Visit;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.core.application.usecase.checklist.SourceVisitorsUseCase;
import vn.sunvibe.survey.core.application.usecase.checklist.SourceVisitorsView;

/**
 * Who made and who recorded the visit of a submitted revision (property-create paper-owner spec 5.2, 7.5), on real rows:
 * both users, also of a revision that no longer stands, and nothing for a draft. Needs Docker.
 */
class SourceVisitorsPostgresTest extends MediaApiTestBase {

	/** A ULID no checklist has. */
	private static final String UNKNOWN_REVISION = "01KCHK0000000000000000000B";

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
	private MediaTestStore store;

	@Autowired
	private MediaTestSwitches switches;

	@Autowired
	private SourceVisitorsUseCase sourceVisitors;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private PassedRevisionFixture fixture;
	private TestUser sale;
	private TestUser colleague;
	private TestUser leader;

	@BeforeAll
	void setUp() throws Exception {
		AcquisitionApiTestSupport api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder,
				ulidGenerator);
		fixture = new PassedRevisionFixture(api, jdbc, ulidGenerator, store, "0983");
		sale = fixture.survey().user("Visitor Sale", "SALE");
		colleague = fixture.survey().user("Visitor Colleague", "SALE");
		leader = fixture.survey().user("Visitor Leader", "SALE_LEADER");
	}

	@BeforeEach
	void open() {
		MediaIntakeFixture.open(jdbc);
		switches.submission(true);
	}

	@AfterEach
	void reset() {
		store.reset();
		switches.reset();
	}

	@AfterAll
	void tearDown() {
		MediaIntakeFixture.reset(jdbc);
		fixture.survey().cleanUp();
	}

	@Test
	void visitors_passedRevision_bothUsers() throws Exception {
		String revision = visitedByColleague("1 Trần Phú").checklistId();

		assertEquals(Map.of(revision, new SourceVisitorsView(colleague.userId(), sale.userId())),
				visitors(List.of(revision)));
	}

	/** An earlier survey still excludes who made or recorded it, so a mark or another status changes no answer. */
	@Test
	void visitors_markedOrFailedRevision_isAnswered() throws Exception {
		String marked = visitedByColleague("2 Trần Phú").checklistId();
		fixture.requalify(leader, marked, "OTHER");
		String failed = visitedByColleague("3 Trần Phú").checklistId();
		jdbc.update("update survey_checklists set status = 'FAILED' where id = ?", failed);

		SourceVisitorsView both = new SourceVisitorsView(colleague.userId(), sale.userId());
		assertEquals(Map.of(marked, both, failed, both), visitors(List.of(marked, failed)));
	}

	@Test
	void visitors_draftOrUnknown_isAbsent() throws Exception {
		Visit visit = fixture.checklists().visited(leader, sale);
		String draft = fixture.checklists().started(sale, visit.appointmentId());
		String submitted = visitedByColleague("4 Trần Phú").checklistId();

		assertEquals(Map.of(submitted, new SourceVisitorsView(colleague.userId(), sale.userId())),
				visitors(List.of(draft, UNKNOWN_REVISION, submitted)));
	}

	@Test
	void visitors_noTransaction_refused() {
		assertThrows(IllegalTransactionStateException.class, () -> sourceVisitors.visitors(List.of(UNKNOWN_REVISION)));
	}

	/** A PASSED revision whose visit the colleague made and the Sale recorded: two users, so a swap is seen. */
	private Passed visitedByColleague(String address) throws Exception {
		Passed passed = fixture.whole(leader, sale, "HOUSE", address);
		assertEquals(1, jdbc.update("update survey_checklist_submissions set visit_performed_by = ? where checklist_id = ?",
				colleague.userId(), passed.checklistId()));
		return passed;
	}

	private Map<String, SourceVisitorsView> visitors(List<String> revisionIds) {
		return new TransactionTemplate(transactionManager).execute(status -> sourceVisitors.visitors(revisionIds));
	}
}
