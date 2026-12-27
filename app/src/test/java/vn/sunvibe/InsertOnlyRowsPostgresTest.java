package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Persistable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivity;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivityType;
import vn.sunvibe.acquisition.core.domain.model.consent.ConsentChannel;
import vn.sunvibe.acquisition.core.domain.model.consent.ConsentPurpose;
import vn.sunvibe.acquisition.core.domain.model.consent.ConsentRecord;
import vn.sunvibe.acquisition.core.domain.model.lead.ConfirmationBasis;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLead;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadIntent;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadIntentChange;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadSource;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus;
import vn.sunvibe.acquisition.core.domain.model.lead.PhoneNumber;
import vn.sunvibe.acquisition.core.domain.model.lead.RequestCode;
import vn.sunvibe.acquisition.core.domain.model.log.OwnerLeadAccessLog;
import vn.sunvibe.acquisition.core.domain.model.territory.SaleTerritoryChange;
import vn.sunvibe.acquisition.core.domain.repository.ConsentRecordDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadAccessLogDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadActivityDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadIntentChangeDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.SaleTerritoryChangeDomainRepository;
import vn.sunvibe.survey.core.domain.model.appointment.AppointmentDetails;
import vn.sunvibe.survey.core.domain.model.appointment.AppointmentEvent;
import vn.sunvibe.survey.core.domain.model.appointment.AppointmentEventType;
import vn.sunvibe.survey.core.domain.model.appointment.AppointmentKind;
import vn.sunvibe.survey.core.domain.model.appointment.AppointmentRevision;
import vn.sunvibe.survey.core.domain.model.appointment.Basis;
import vn.sunvibe.survey.core.domain.model.appointment.LeadLocationSnapshot;
import vn.sunvibe.survey.core.domain.model.appointment.MeetingLocation;
import vn.sunvibe.survey.core.domain.model.appointment.SurveyAppointment;
import vn.sunvibe.survey.core.domain.model.appointment.SurveyAppointmentId;
import vn.sunvibe.survey.core.domain.model.appointment.SurveyIntent;
import vn.sunvibe.survey.core.domain.model.appointment.VisitRecordKind;
import vn.sunvibe.survey.core.domain.model.checklist.ChecklistGroup;
import vn.sunvibe.survey.core.domain.model.checklist.ChecklistSave;
import vn.sunvibe.survey.core.domain.model.checklist.ChecklistTakeoverRow;
import vn.sunvibe.survey.core.domain.model.checklist.SurveyChecklist;
import vn.sunvibe.survey.core.domain.model.checklist.SurveyChecklistId;
import vn.sunvibe.survey.core.domain.model.checklist.TakeoverKind;
import vn.sunvibe.survey.core.domain.model.log.SurveyAccessLog;
import vn.sunvibe.survey.core.domain.model.resumption.SurveyResumption;
import vn.sunvibe.survey.core.domain.model.security.SecurityAction;
import vn.sunvibe.survey.core.domain.model.security.SecurityOutcome;
import vn.sunvibe.survey.core.domain.model.security.SecurityResourceType;
import vn.sunvibe.survey.core.domain.model.security.SurveySecurityEvent;
import vn.sunvibe.survey.core.domain.repository.appointment.SurveyAppointmentDomainRepository;
import vn.sunvibe.survey.core.domain.repository.appointment.SurveyResumptionDomainRepository;
import vn.sunvibe.survey.core.domain.repository.checklist.SurveyChecklistDomainRepository;
import vn.sunvibe.survey.core.domain.repository.checklist.SurveyChecklistSaveDomainRepository;
import vn.sunvibe.survey.core.domain.repository.checklist.SurveyChecklistTakeoverDomainRepository;
import vn.sunvibe.survey.core.domain.repository.common.SurveyAccessLogDomainRepository;
import vn.sunvibe.survey.core.domain.repository.common.SurveySecurityEventDomainRepository;
import vn.sunvibe.survey.core.infrastructure.persistence.adapter.appointment.SurveyAppointmentHistoryRepositoryAdapter;
import vn.sunvibe.survey.core.infrastructure.persistence.mapper.manual.SurveyAppointmentHistoryEntityMapper;
import vn.sunvibe.survey.core.infrastructure.persistence.repository.appointment.SurveyAppointmentEventJpaRepository;
import vn.sunvibe.survey.core.infrastructure.persistence.repository.appointment.SurveyAppointmentRevisionJpaRepository;

/**
 * The histories and logs of acquisition and survey, whose rows are only ever added under an id the application draws:
 * writing one is a plain insert, one statement, and the primary key refuses an id that is there. Every row goes through
 * its own adapter on a real PostgreSQL. The annotations are those of {@code ChecklistPersistencePostgresTest}, so they
 * share one context. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import({PostgresContainerConfig.class, HibernateStatementCounter.Config.class})
@ExtendWith(OutputCaptureExtension.class)
class InsertOnlyRowsPostgresTest {

	static final List<String> TABLES = List.of("owner_lead_access_logs", "owner_lead_activities",
			"owner_lead_intent_changes", "sale_territory_changes", "survey_access_logs", "survey_appointment_events",
			"survey_appointment_revisions", "survey_checklist_saves", "survey_checklist_takeovers", "survey_resumptions",
			"survey_security_events");

	private static final long ID = 501L;
	private static final Instant T0 = Instant.parse("2026-12-24T03:00:00Z");
	private static final String SALE = "01JSALEAAAAAAAAAAAAAAAAAAA";
	private static final String LEADER = "01JLEADERAAAAAAAAAAAAAAAAA";
	private static final LocalDate DAY = LocalDate.parse("2026-12-24");

	@Autowired
	private ConsentRecordDomainRepository consents;

	@Autowired
	private OwnerLeadDomainRepository leads;

	@Autowired
	private OwnerLeadAccessLogDomainRepository leadAccessLogs;

	@Autowired
	private OwnerLeadActivityDomainRepository activities;

	@Autowired
	private OwnerLeadIntentChangeDomainRepository intentChanges;

	@Autowired
	private SaleTerritoryChangeDomainRepository territoryChanges;

	@Autowired
	private SurveyAppointmentDomainRepository appointments;

	@Autowired
	private SurveyAppointmentRevisionJpaRepository revisionRows;

	@Autowired
	private SurveyAppointmentEventJpaRepository eventRows;

	@Autowired
	private SurveyAppointmentHistoryEntityMapper historyMapper;

	@Autowired
	private SurveyResumptionDomainRepository resumptions;

	@Autowired
	private SurveyChecklistDomainRepository checklists;

	@Autowired
	private SurveyChecklistSaveDomainRepository saves;

	@Autowired
	private SurveyChecklistTakeoverDomainRepository takeovers;

	@Autowired
	private SurveyAccessLogDomainRepository surveyAccessLogs;

	@Autowired
	private SurveySecurityEventDomainRepository securityEvents;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	private final Map<String, Writer> writers = new LinkedHashMap<>();

	/** Writes a row with this id; another number is another content, valid beside the first. */
	private interface Writer {
		void write(long id, int number);
	}

	@BeforeEach
	void writeParents() {
		clean();
		OwnerLead lead = lead();
		OwnerLeadId leadId = lead.getId();
		String leadValue = leadId.getValue();
		LeadLocationSnapshot place = new LeadLocationSnapshot("12 Bach Dang", "48", "Da Nang", "20194", "Hai Chau", null);
		AppointmentDetails details = AppointmentDetails.of(T0, 60, MeetingLocation.fromLead(place), null, null, null);
		SurveyAppointment visit = SurveyAppointment.book(SurveyAppointmentId.generate(), leadValue, 1,
				AppointmentKind.FIRST, null, null, SurveyIntent.LONG_TERM_RENT, 1, place, details, null, SALE, false, null,
				SALE, T0.minusSeconds(86_400));
		visit.recordVisit(T0, "Visited", SALE, SALE, VisitRecordKind.OWN, null, null, T0.plusSeconds(7_200));
		appointments.save(visit);
		SurveyChecklist checklist = SurveyChecklist.start(SurveyChecklistId.generate(), leadValue, 1, visit.getId(), 1,
				SALE, T0.plusSeconds(7_200));
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> checklists.insert(checklist));
		Basis basis = new Basis(DAY, "Told by phone");

		writers.put("owner_lead_access_logs", (id, number) -> leadAccessLogs.save(
				OwnerLeadAccessLog.create(id, leadId, SALE, T0.plusSeconds(number))));
		writers.put("owner_lead_activities", (id, number) -> activities.save(note(id, leadId, number)));
		writers.put("owner_lead_intent_changes", (id, number) -> intentChanges.save(OwnerLeadIntentChange.load(id, leadId,
				OwnerLeadIntent.LONG_TERM_RENT, Optional.empty(), OwnerLeadIntent.SHORT_TERM_RENT, Optional.empty(),
				"reason " + number, new ConfirmationBasis(DAY, "Told by phone"), SALE, 2, T0)));
		writers.put("sale_territory_changes", (id, number) -> territoryChanges.save(
				SaleTerritoryChange.create(id, "20194", null, SALE, LEADER, T0.plusSeconds(number))));
		writers.put("survey_access_logs", (id, number) -> surveyAccessLogs.save(
				SurveyAccessLog.create(id, leadValue, SALE, T0.plusSeconds(number))));
		writers.put("survey_appointment_events", (id, number) -> history(id).saveEvents(visit.getId(), List.of(
				new AppointmentEvent(AppointmentEventType.CHANGED, SALE, T0, null, null, null, null, "note " + number))));
		writers.put("survey_appointment_revisions", (id, number) -> history(id).saveRevisions(visit.getId(), List.of(
				new AppointmentRevision(10 + number, T0, details, "reason " + number, SALE))));
		writers.put("survey_checklist_saves", (id, number) -> saves.save(new ChecklistSave(id, checklist.getId(),
				ChecklistGroup.TERMS, number, SALE, T0, null)));
		writers.put("survey_checklist_takeovers", (id, number) -> takeovers.save(new ChecklistTakeoverRow(id,
				checklist.getId(), number, TakeoverKind.TAKEOVER, SALE, LEADER, "reason " + number, basis, null, T0)));
		writers.put("survey_resumptions", (id, number) -> resumptions.save(SurveyResumption.create(id, leadValue,
				visit.getId(), "reason " + number, basis, SALE, T0)));
		writers.put("survey_security_events", (id, number) -> securityEvents.save(new SurveySecurityEvent(id, SALE,
				leadValue, SecurityResourceType.LEAD, leadValue, SecurityAction.READ, SecurityOutcome.NOT_VISIBLE, null,
				T0.plusSeconds(number), null)));
	}

	@AfterEach
	void clean() {
		for (String table : List.of("survey_security_events", "survey_checklist_saves", "survey_checklist_takeovers",
				"survey_checklist_groups", "survey_checklists", "survey_access_logs", "survey_resumptions",
				"survey_appointment_events", "survey_appointment_revisions", "survey_appointments",
				"owner_intake_idempotency_keys", "owner_lead_duplicate_candidates", "owner_lead_intent_changes",
				"owner_lead_activities", "owner_lead_access_logs", "owner_leads", "consent_records",
				"sale_territory_changes")) {
			jdbc.update("DELETE FROM " + table);
		}
	}

	/** A new entity of these modules with an id the application draws belongs in the list, or needs a reason not to. */
	@Test
	void tables_areAllThatTakeANumberFromTheApplication() {
		assertEquals(TABLES, List.copyOf(entities().keySet()));
		assertEquals(TABLES, writers.keySet().stream().sorted().toList());
	}

	/** Neither the exception nor the log holds a text of the row; every row names SALE. */
	@ParameterizedTest
	@FieldSource("TABLES")
	void save_idThatIsThere_refusedAndTheFirstRowStays(String table, CapturedOutput output) {
		Writer writer = writers.get(table);
		writer.write(ID, 1);
		writer.write(ID + 1, 2);
		String first = row(table, ID);
		String second = row(table, ID + 1);

		DataIntegrityViolationException refused = assertThrows(DataIntegrityViolationException.class,
				() -> writer.write(ID, 3));

		assertTrue(refused.getMessage().contains(table + "_pkey"), refused.getMessage());
		for (Throwable cause = refused; cause != null; cause = cause.getCause()) {
			assertNoTextOfTheRow(String.valueOf(cause.getMessage()));
		}
		assertTrue(output.getAll().contains(table + "_pkey"), "the refusal is in the log");
		assertNoTextOfTheRow(output.getAll());
		assertEquals(first, row(table, ID));
		assertEquals(second, row(table, ID + 1));
	}

	@ParameterizedTest
	@FieldSource("TABLES")
	void save_newRow_isOneStatement(String table) throws Exception {
		HibernateStatementCounter.Measured measured = HibernateStatementCounter.onThisThread(
				() -> writers.get(table).write(ID, 1));

		assertEquals(1, measured.statements(), () -> "other threads meanwhile: " + measured.others());
		assertFalse(row(table, ID).isEmpty());
	}

	/** Only a row built in code is new; a loaded one is not, so Spring Data's delete would not pass over it. */
	@ParameterizedTest
	@FieldSource("TABLES")
	void load_storedRow_isNotNew(String table) {
		writers.get(table).write(ID, 1);

		try (EntityManager entityManager = entityManagerFactory.createEntityManager()) {
			Persistable<?> loaded = assertInstanceOf(Persistable.class,
					entityManager.find(entities().get(table), ID));
			assertEquals(ID, loaded.getId());
			assertFalse(loaded.isNew());
		}
	}

	/** The refusal ends the whole transaction: what the command wrote beside the row goes with it. */
	@Test
	void save_idThatIsThere_theCommandsOtherRowsAreRolledBack() {
		writers.get("survey_access_logs").write(ID, 1);

		assertThrows(DataIntegrityViolationException.class,
				() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
					writers.get("owner_lead_activities").write(ID, 1);
					writers.get("survey_access_logs").write(ID, 2);
				}));

		assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM owner_lead_activities", Integer.class));
	}

	// ==================== helpers ====================

	private static void assertNoTextOfTheRow(String text) {
		for (String value : List.of(SALE, "reason 3", "note 3", "Told by phone")) {
			assertFalse(text.contains(value), value);
		}
	}

	/** By table: the entities of these modules with a number for an id that no mapping generates. */
	private Map<String, Class<?>> entities() {
		Map<String, Class<?>> found = new TreeMap<>();
		entityManagerFactory.getMetamodel().getEntities().forEach(entity -> {
			Class<?> type = entity.getJavaType();
			boolean assignedNumber = type.getName().matches("vn\\.sunvibe\\.(acquisition|survey)\\..*")
					&& List.of(type.getDeclaredFields()).stream().anyMatch(field -> field.isAnnotationPresent(Id.class)
							&& field.getType() == Long.class && !field.isAnnotationPresent(GeneratedValue.class));
			if (assignedNumber) {
				found.put(type.getAnnotation(Table.class).name(), type);
			}
		});
		return found;
	}

	private String row(String table, long id) {
		return jdbc.queryForObject("SELECT to_jsonb(t)::text FROM " + table + " t WHERE id = ?", String.class, id);
	}

	/** The adapter draws the ids itself, so it gets a generator that gives this one. */
	private SurveyAppointmentHistoryRepositoryAdapter history(long id) {
		return new SurveyAppointmentHistoryRepositoryAdapter(revisionRows, eventRows, historyMapper, () -> id);
	}

	private static OwnerLeadActivity note(long id, OwnerLeadId leadId, int number) {
		return OwnerLeadActivity.load(id, leadId, OwnerLeadActivityType.NOTE_ADDED, SALE, null, null, null, null,
				"note " + number, null, null, T0, null, null, null);
	}

	private OwnerLead lead() {
		ConsentRecord consent = ConsentRecord.create(ConsentRecord.CURRENT_NOTICE_VERSION,
				ConsentPurpose.OWNER_INTAKE_CONTACT, ConsentChannel.WEB, "a".repeat(64), null, T0);
		consents.save(consent);
		OwnerLead lead = OwnerLead.load(OwnerLeadId.generate(), RequestCode.generate(new SecureRandom()),
				OwnerLeadStatus.ASSIGNED, OwnerLeadIntent.LONG_TERM_RENT, OwnerLeadSource.WEB, "Tran Thi B",
				PhoneNumber.parse("0901234567"), null, "48", "Đà Nẵng", "20194", "Hải Châu", "12 a", "12 a",
				Optional.empty(), null, Optional.empty(), null, null, null, consent.getId(), "{}", SALE, null, null, null,
				T0, T0, null, 1);
		leads.save(lead);
		return lead;
	}
}
