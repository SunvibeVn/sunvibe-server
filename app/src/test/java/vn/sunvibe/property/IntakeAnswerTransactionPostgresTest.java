package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeViewer;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.IntakeCompletionUseCase;
import vn.sunvibe.property.core.application.usecase.intake.IntakeCompletionUseCase.CompletionResult;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;

/**
 * An intake command that reads its answer after its commit reads all of it in one transaction (SV-173), so without
 * open-in-view it takes one connection for that and not one per statement. The context of the statement counting classes
 * ({@link StatementCounter.Config}). Needs Docker.
 */
@Import(StatementCounter.Config.class)
class IntakeAnswerTransactionPostgresTest extends IntakeApiTestBase {

	@Autowired
	private StatementCounter counter;

	@Autowired
	private IntakeCompletionUseCase completions;

	@Override
	String phonePrefix() {
		return "0812";
	}

	/** A repeat stores nothing and answers as the first one did: the command is one transaction, its answer the other. */
	@Test
	void completion_answer_isReadInOneTransaction() throws Exception {
		Passed passed = house(unique("Bạch Đằng"));
		JsonNode stored = createdHouse(passed, owner());
		String hash = String.valueOf(intakeRow(passed.leadId()).get("preview_hash"));
		long version = versionOf(sale, passed.leadId());
		IntakeActor actor = new IntakeActor(new IntakeViewer(sale.userId(), false), true, false, false);
		AtomicReference<CompletionResult> repeated = new AtomicReference<>();

		long connections = counter.connections(
				() -> repeated.set(completions.complete(passed.leadId(), actor, version, hash)));

		assertEquals(stored.path("propertyId").asString(), repeated.get().propertyId());
		assertEquals(2, connections);
	}
}
