package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import vn.sunvibe.EmptyTablePlan;
import vn.sunvibe.survey.core.infrastructure.persistence.support.MediaSql;

/**
 * The sweep, clean-up, job and grouping queries use their partial indexes (survey-media spec 5.2; plan Task A4, SM-35
 * EXPLAIN): the generic plan of each query of the adapters must search the index. It is made on empty copies of the tables
 * with sequential scans off ({@link EmptyTablePlan}), so an empty table cannot hide a missing index and the rows of
 * other tests cannot make PostgreSQL choose another one. A partial index is usable only when the query repeats its
 * predicate as literals, never as bound parameters.
 */
class MediaQueryPlanPostgresTest extends MediaApiTestBase {

	private static final Pattern NAMED = Pattern.compile(":([a-zA-Z]+)");
	private static final Map<String, String> VALUES = Map.of(
			"cutoff", "'2026-11-01T00:00:00Z'",
			"now", "'2026-11-01T00:00:00Z'",
			"since", "'2026-11-01T00:00:00Z'",
			"limit", "100",
			"kind", "'PROCESS'",
			"resourceType", "'MEDIA_LIST'",
			"userId", "'01JSA1EMED1A00000000000001'",
			"checklistId", "'01JCHECKMED1A0000000000001'");

	private static final List<String> TABLES = List.of("survey_media", "survey_media_jobs", "survey_access_logs");

	@Autowired
	private DataSource dataSource;

	@Test
	void expireAwaiting_usesPartialCreatedAtIndex() {
		assertUses(MediaSql.FIND_AWAITING_CREATED_BEFORE, "idx_survey_media_awaiting_created", "created_at");
	}

	@Test
	void staleReceiving_usesPartialReceiveIndex() {
		assertUses(MediaSql.FIND_RECEIVING_STARTED_BEFORE, "idx_survey_media_receiving_started", "receive_started_at");
	}

	@Test
	void processingOverdue_usesPartialIndex() {
		assertUses(MediaSql.FIND_PROCESSING_RECEIVED_BEFORE, "idx_survey_media_processing_received", "content_received_at");
	}

	@Test
	void sourceNotDeleted_usesPartialIndex() {
		assertUses(MediaSql.FIND_SOURCES_NOT_DELETED_BEFORE, "idx_survey_media_source_pending", "content_received_at");
	}

	@Test
	void deletionDue_usesPartialIndex() {
		assertUses(MediaSql.FIND_DELETIONS_REQUESTED_BEFORE, "idx_survey_media_deletion_due", "content_delete_requested_at");
	}

	@Test
	void expiredRecordsCleanup_usesPartialIndex() {
		assertUses(MediaSql.FIND_EXPIRED_FINISHED_BEFORE, "idx_survey_media_expired_finished", "finished_at");
	}

	@Test
	void pendingJobs_usesPartialKindDueIndex() {
		assertUses(MediaSql.FIND_PENDING_JOBS_DUE, "idx_survey_media_jobs_pending_kind_due", "kind", "due_at");
	}

	@Test
	void mediaListRow_usesPartialIndex() {
		assertUses(MediaSql.HAS_RECENT_MEDIA_LIST_ROW, "idx_survey_access_logs_media_list", "user_id", "resource_id",
				"accessed_at");
	}

	/** The check can fail: with its predicate bound, the same query cannot use the partial index. */
	@Test
	void mediaListRow_predicateBound_cannotUseThePartialIndex() {
		String bound = MediaSql.HAS_RECENT_MEDIA_LIST_ROW.replace("'MEDIA_LIST'", ":resourceType");

		String plan = plan(bound);

		assertFalse(plan.contains("idx_survey_access_logs_media_list"), plan);
		assertTrue(plan.contains("idx_survey_access_logs_user_id"), plan);
	}

	private void assertUses(String namedSql, String index, String... columns) {
		String plan = plan(namedSql);

		assertTrue(EmptyTablePlan.searches(plan, index, columns), "expected a search of " + index + " by "
				+ List.of(columns) + " in the generic plan of\n" + namedSql + "\n" + plan);
	}

	private String plan(String namedSql) {
		List<String> names = new ArrayList<>();
		Map<String, Integer> positions = new LinkedHashMap<>();
		Matcher matcher = NAMED.matcher(namedSql);
		StringBuilder prepared = new StringBuilder();
		while (matcher.find()) {
			String name = matcher.group(1);
			Integer position = positions.get(name);
			if (position == null) {
				names.add(name);
				position = names.size();
				positions.put(name, position);
			}
			matcher.appendReplacement(prepared, "\\$" + position);
		}
		matcher.appendTail(prepared);
		List<String> arguments = names.stream().map(name -> {
			String value = VALUES.get(name);
			if (value == null) {
				throw new IllegalArgumentException("no test value for :" + name);
			}
			return value;
		}).toList();

		return EmptyTablePlan.of(dataSource, TABLES, prepared.toString(), arguments);
	}
}
