package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.survey.MediaApiTestSupport.Row;
import vn.sunvibe.survey.core.application.usecase.media.SurveyPhotoContentUseCase;
import vn.sunvibe.survey.core.infrastructure.persistence.support.MediaSql;

/**
 * Survey's yes or no for a file's hash on a real PostgreSQL (ADR-013 decision 1; listing-publish E06-S12 spec 5.7): the
 * file of every photo whose bytes arrived and each of its copies, nothing else, only inside the caller's transaction, and
 * through the index of each table. The annotations are those of {@code ListingPhotoPersistencePostgresTest}, so this
 * class shares its context. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class SurveyPhotoContentPostgresTest {

	private static final String LEAD = "01JLEADSVPHOTCNT0000000001";

	@Autowired
	private SurveyPhotoContentUseCase photoContent;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private MediaApiTestSupport media;
	private String checklist;

	@BeforeEach
	void checklistOfTheLead() {
		media = new MediaApiTestSupport(null, jdbc);
		checklist = MediaTestRows.checklist(jdbc, LEAD, 1);
	}

	@AfterEach
	void deleteRows() {
		MediaTestRows.delete(jdbc, List.of(LEAD));
	}

	/** Removed, rejected and failed photos are survey photos all the same; so is each copy of a finished one. */
	@Test
	void existsWithContent_sourceOrVariant_true() {
		for (Row row : List.of(Row.PROCESSING, Row.READY, Row.REJECTED, Row.FAILED, Row.CANCELLED, Row.REMOVED_READY)) {
			String source = MediaApiTestSupport.sha("source-" + row);
			photo(row, source);
			assertTrue(exists(source), row.name());
		}

		String finished = photo(Row.READY, MediaApiTestSupport.sha("source-with-copies"));
		for (String variant : List.of("FULL", "PREVIEW", "THUMBNAIL")) {
			String copy = MediaApiTestSupport.sha("copy-" + variant);
			assertFalse(exists(copy), variant);
			jdbc.update("insert into survey_media_variants (media_id, variant, attempt, storage_key, sha256, size_bytes,"
					+ " width, height, processor_version, created_at) values (?, ?, 1, ?, ?, 1000, 400, 300, 'test-9', ?)",
					finished, variant, "media/" + finished + "/1/" + variant, copy, Timestamp.from(Instant.now()));
			assertTrue(exists(copy), variant);
		}
	}

	/** A hash that was only declared belongs to no file yet. */
	@Test
	void existsWithContent_noContentOrUnknown_false() {
		String awaiting = MediaApiTestSupport.sha("awaiting");
		photo(Row.AWAITING_CONTENT, awaiting);
		String receiving = MediaApiTestSupport.sha("receiving");
		media.receiving(photo(Row.AWAITING_CONTENT, receiving));
		String expired = MediaApiTestSupport.sha("expired");
		photo(Row.UPLOAD_EXPIRED, expired);

		assertAll(
				() -> assertFalse(exists(awaiting), "AWAITING_CONTENT"),
				() -> assertFalse(exists(receiving), "RECEIVING"),
				() -> assertFalse(exists(expired), "UPLOAD_EXPIRED"),
				() -> assertFalse(exists(MediaApiTestSupport.sha("unknown")), "unknown"));
	}

	@Test
	void existsWithContent_noTransaction_refused() {
		assertThrows(IllegalTransactionStateException.class,
				() -> photoContent.existsWithContent(MediaApiTestSupport.sha("any")));
	}

	/** Both tables grow with every survey photo, and each listing upload asks twice. */
	@Test
	void existsWithContent_bothReads_useTheirIndex() {
		String plan = tx(() -> {
			jdbc.execute("SET LOCAL enable_seqscan = off");
			jdbc.execute("SET LOCAL plan_cache_mode = force_generic_plan");
			jdbc.execute("PREPARE survey_photo_content_plan (varchar) AS "
					+ MediaSql.EXISTS_WITH_CONTENT.replace(":sha256", "$1"));
			List<String> lines = jdbc.queryForList(
					"EXPLAIN EXECUTE survey_photo_content_plan ('" + "a".repeat(64) + "')", String.class);
			jdbc.execute("DEALLOCATE survey_photo_content_plan");
			return String.join("\n", lines);
		});

		assertAll(
				() -> assertTrue(indexCondition(plan, "idx_survey_media_source_sha256"), plan),
				() -> assertTrue(indexCondition(plan, "idx_survey_media_variants_sha256"), plan));
	}

	/** The plan scans the index by a condition on it: with sequential scans off, a whole index may be read instead. */
	private static boolean indexCondition(String plan, String index) {
		int scan = plan.indexOf(index);
		if (scan < 0) {
			return false;
		}
		int nextLine = plan.indexOf('\n', scan);
		return nextLine >= 0 && plan.substring(nextLine).stripLeading().startsWith("Index Cond:");
	}

	private String photo(Row row, String sha256) {
		return media.insertPhoto(checklist, MediaTestRows.SALE, row, Instant.now().minusSeconds(300), sha256);
	}

	private boolean exists(String sha256) {
		return tx(() -> photoContent.existsWithContent(sha256));
	}

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}
}
