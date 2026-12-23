package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import vn.sunvibe.EmptyTablePlan;
import vn.sunvibe.survey.core.infrastructure.persistence.support.MediaSql;

/**
 * The worker's claim reads the pending PROCESS jobs through the partial index on kind and due time and never scans the
 * done ones (survey-media spec 4.4 step 3, 5.2; plan Task A15). The plan is made on empty copies of the tables with
 * sequential scans off ({@link EmptyTablePlan}), as {@code MediaQueryPlanPostgresTest} does. Needs Docker.
 */
class MediaJobClaimExplainPostgresTest extends MediaApiTestBase {

	@Autowired
	private DataSource dataSource;

	@Test
	void claim_usesPartialIndexAndNoScanOfDoneJobs() {
		String sql = MediaSql.CLAIM_NEXT_PROCESS.replace(":token", "$1").replace(":leaseUntil", "$2")
				.replace(":now", "$3").replace(":hourStart", "$4").replace(":excluded", "$5");

		String plan = EmptyTablePlan.of(dataSource,
				List.of("survey_media_jobs", "survey_media", "survey_media_read_budgets"), sql,
				List.of("'01JTOKEN000000000000000001'", "now() + interval '5 minutes'", "now()",
						"date_trunc('hour', now())", "'-'"));

		// Only the list of due jobs has a condition on kind; the row the claim locks is read from the same table
		assertTrue(EmptyTablePlan.searches(plan, "idx_survey_media_jobs_pending_kind_due", "kind", "due_at"), plan);
		assertFalse(plan.contains("Seq Scan on survey_media_jobs"), plan);
	}
}
