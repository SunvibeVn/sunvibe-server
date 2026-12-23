package vn.sunvibe.property;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.springframework.jdbc.core.JdbcTemplate;

import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;

/**
 * The health row of the listing photos' intake for the API tests (listing-publish E06-S13 spec 3.7, 5.5, plan P11), after
 * survey's {@code MediaIntakeFixture}: the migration seeds it paused, so a test that adds a photo opens it first. Its
 * times are the JVM's.
 */
public final class ListingPhotoHealthFixture {

	private ListingPhotoHealthFixture() {
	}

	/** Open: no pause, and a whole sweep just now. */
	public static void open(JdbcTemplate jdbc) {
		jdbc.update("update listing_media_health set intake_paused_since = null, pause_reason = null, last_sweep_ok_at = ?"
				+ " where id = 1", now());
	}

	/** Paused for the reason, as a failed probe or sweep leaves it. */
	public static void pause(JdbcTemplate jdbc, PhotoPauseReason reason) {
		jdbc.update("update listing_media_health set intake_paused_since = ?, pause_reason = ? where id = 1", now(),
				reason.name());
	}

	/** The row as the migration seeds it: paused, never swept. */
	public static void reset(JdbcTemplate jdbc) {
		jdbc.update("update listing_media_health set failure_seq = 0, last_failure_at = null, last_sweep_ok_at = null,"
				+ " last_probe_ok_at = null, last_worker_beat_at = null, intake_paused_since = ?,"
				+ " pause_reason = 'NOT_STARTED' where id = 1", now());
	}

	private static Timestamp now() {
		return Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MICROS));
	}
}
