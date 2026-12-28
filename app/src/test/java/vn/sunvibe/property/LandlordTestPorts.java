package vn.sunvibe.property;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import vn.sunvibe.integration.AcquisitionLeadPhoneAdapter;
import vn.sunvibe.integration.AuthCheckerDirectoryAdapter;
import vn.sunvibe.integration.AuthStaffContactAdapter;
import vn.sunvibe.integration.BrokerageUnitAgreementAdapter;
import vn.sunvibe.integration.SurveySourceVisitorAdapter;
import vn.sunvibe.property.core.application.shared.PaperPathSwitch;
import vn.sunvibe.property.core.application.shared.external.agreement.UnitAgreementPort;
import vn.sunvibe.property.core.application.shared.external.lead.LeadPhoneFacts;
import vn.sunvibe.property.core.application.shared.external.lead.LeadPhonePort;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorFacts;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorPort;
import vn.sunvibe.property.core.application.shared.external.user.CheckerDirectoryPort;
import vn.sunvibe.property.core.application.shared.external.user.StaffContactPort;
import vn.sunvibe.property.core.infrastructure.persistence.support.ShortRowWait;
import vn.sunvibe.shared.transaction.LockWaitPort;

/**
 * The paper switch and the ports of the landlord checks, set by a test at run time, so that every paper test shares one
 * Spring context (in the way of {@code MediaTestSwitches}). The switch is on; a port passes the question to the real adapter
 * and counts the call. A test may have a port leave its answer out or fail, but never have it say something the provider did
 * not say. {@link #reset()} after each test.
 */
final class LandlordTestPorts implements PaperPathSwitch, StaffContactPort, LeadPhonePort, SourceVisitorPort,
		UnitAgreementPort, CheckerDirectoryPort {

	/** What a port does with a question. */
	enum Mode {
		REAL, LEAVES_OUT, FAILS
	}

	private final StaffContactPort staffContacts;
	private final LeadPhonePort leadPhones;
	private final SourceVisitorPort sourceVisitors;
	private final UnitAgreementPort agreements;
	private final CheckerDirectoryPort checkers;
	private final RowWait rowWait;

	private volatile boolean paperPath = true;
	private volatile Mode staffContact = Mode.REAL;
	private volatile Mode leadPhone = Mode.REAL;
	private volatile String leadWithoutAnswer;
	private volatile Mode visitor = Mode.REAL;
	private volatile Mode agreement = Mode.REAL;
	private volatile Mode checker = Mode.REAL;
	private final AtomicInteger staffContactCalls = new AtomicInteger();
	private final AtomicInteger leadPhoneCalls = new AtomicInteger();
	private final AtomicInteger visitorCalls = new AtomicInteger();
	private final AtomicInteger agreementCalls = new AtomicInteger();
	private final AtomicInteger checkerCalls = new AtomicInteger();

	private LandlordTestPorts(StaffContactPort staffContacts, LeadPhonePort leadPhones, SourceVisitorPort sourceVisitors,
			UnitAgreementPort agreements, CheckerDirectoryPort checkers, RowWait rowWait) {
		this.staffContacts = staffContacts;
		this.leadPhones = leadPhones;
		this.sourceVisitors = sourceVisitors;
		this.agreements = agreements;
		this.checkers = checkers;
		this.rowWait = rowWait;
	}

	@Override
	public boolean on() {
		return paperPath;
	}

	@Override
	public Map<String, Boolean> standings(Set<String> phones) {
		return answer(staffContact, staffContactCalls, Map::of, () -> staffContacts.standings(phones));
	}

	@Override
	public Optional<LeadPhoneFacts> facts(String leadId, String phoneOrNull) {
		Mode mode = leadId.equals(leadWithoutAnswer) ? Mode.LEAVES_OUT : leadPhone;
		return answer(mode, leadPhoneCalls, Optional::empty, () -> leadPhones.facts(leadId, phoneOrNull));
	}

	@Override
	public Map<String, SourceVisitorFacts> visitors(Set<String> revisionIds) {
		return answer(visitor, visitorCalls, Map::of, () -> sourceVisitors.visitors(revisionIds));
	}

	/** Without an answer it reads as yes, as the port says. */
	@Override
	public boolean anyUnfinished(Set<String> unitIds) {
		return answer(agreement, agreementCalls, () -> true, () -> agreements.anyUnfinished(unitIds));
	}

	/** Without an answer nobody can check any more. */
	@Override
	public Set<String> activeCheckers() {
		return answer(checker, checkerCalls, Set::of, checkers::activeCheckers);
	}

	private static <T> T answer(Mode mode, AtomicInteger calls, Supplier<T> leftOut, Supplier<T> real) {
		calls.incrementAndGet();
		return switch (mode) {
			case REAL -> real.get();
			case LEAVES_OUT -> leftOut.get();
			case FAILS -> throw new IllegalStateException("The provider does not answer.");
		};
	}

	void paperPath(boolean on) {
		paperPath = on;
	}

	void staffContact(Mode mode) {
		staffContact = mode;
	}

	void leadPhone(Mode mode) {
		leadPhone = mode;
	}

	/** Nobody can say anything about the phone of this one lead. */
	void noAnswerAbout(String leadId) {
		leadWithoutAnswer = leadId;
	}

	void visitor(Mode mode) {
		visitor = mode;
	}

	void agreement(Mode mode) {
		agreement = mode;
	}

	void checker(Mode mode) {
		checker = mode;
	}

	/**
	 * Runs a race in which the wait for a landlord's record has the limit of the command, as every other wait, and not its own
	 * 3 seconds: no command leaves the queue before a slow machine has the other one there. A wait that ends all the same
	 * answers 503, and not the 409 that a changed record answers. The wait for the account of an owner, which has the same
	 * limit, goes with it.
	 */
	<T> T withRecordWaitOfTheCommand(Callable<T> race) throws Exception {
		rowWait.ofTheCommand = true;
		try {
			return race.call();
		} finally {
			rowWait.ofTheCommand = false;
		}
	}

	/** Every provider throws from now on. */
	void allFail() {
		staffContact = Mode.FAILS;
		leadPhone = Mode.FAILS;
		visitor = Mode.FAILS;
		agreement = Mode.FAILS;
		checker = Mode.FAILS;
	}

	/** Since the last {@link #reset()}: a paper test that expects no call of a provider asks this. */
	int calls() {
		return staffContactCalls.get() + leadPhoneCalls.get() + visitorCalls.get() + agreementCalls.get()
				+ checkerCalls.get();
	}

	int staffContactCalls() {
		return staffContactCalls.get();
	}

	void reset() {
		paperPath = true;
		leadWithoutAnswer = null;
		staffContact = Mode.REAL;
		leadPhone = Mode.REAL;
		visitor = Mode.REAL;
		agreement = Mode.REAL;
		checker = Mode.REAL;
		staffContactCalls.set(0);
		leadPhoneCalls.set(0);
		visitorCalls.set(0);
		agreementCalls.set(0);
		checkerCalls.set(0);
	}

	/** The real wait of 3 seconds, but in {@link LandlordTestPorts#withRecordWaitOfTheCommand}. */
	static final class RowWait extends ShortRowWait {

		private volatile boolean ofTheCommand;

		private RowWait(JdbcTemplate jdbcTemplate, LockWaitPort lockWaits) {
			super(jdbcTemplate, lockWaits);
		}

		@Override
		public <T> T within(Supplier<T> lock) {
			return ofTheCommand ? lock.get() : super.within(lock);
		}
	}

	/** Imported by {@link LandlordApiTestBase}: the stand-in wins over the configured switch and the adapters. */
	@TestConfiguration(proxyBeanMethods = false)
	static class Config {

		@Bean
		@Primary
		RowWait landlordTestRowWait(JdbcTemplate jdbcTemplate, LockWaitPort lockWaits) {
			return new RowWait(jdbcTemplate, lockWaits);
		}

		@Bean
		@Primary
		LandlordTestPorts landlordTestPorts(AuthStaffContactAdapter staffContacts, AcquisitionLeadPhoneAdapter leadPhones,
				SurveySourceVisitorAdapter sourceVisitors, ObjectProvider<BrokerageUnitAgreementAdapter> agreements,
				AuthCheckerDirectoryAdapter checkers, RowWait rowWait) {
			// Looked up at the call: the provider's service reads intakes, whose owners ask this very bean about a phone
			return new LandlordTestPorts(staffContacts, leadPhones, sourceVisitors,
					unitIds -> agreements.getObject().anyUnfinished(unitIds), checkers, rowWait);
		}
	}
}
