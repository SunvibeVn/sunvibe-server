package vn.sunvibe.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.annotation.Schedules;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

/**
 * The methods that run by themselves. The classes are read and not the tasks of a context, because the test profile turns
 * crons off. Whoever adds a job adds its line here: every job runs on each instance, on the one thread of Boot's scheduler.
 */
class ScheduledJobsArchTest {

	private static final List<String> JOBS = List.of(
			"acquisition.core.infrastructure.scheduling.IdempotencyKeyCleanupJob.purgeExpiredIdempotencyKeys",
			"acquisition.core.infrastructure.scheduling.WorkNoticeJob.announceNewWork",
			"auth.core.infrastructure.scheduling.AuditLogCleanupJob.purgeOldAuditEvents",
			"auth.core.infrastructure.scheduling.EmailNotificationJob.deliverDueNotices",
			"auth.core.infrastructure.scheduling.IdCardKeyRotationJob.rewriteNextBatch",
			"auth.core.infrastructure.scheduling.PendingAccountCleanupJob.deactivateExpiredPendingAccounts",
			"auth.core.infrastructure.scheduling.RefreshTokenCleanupJob.purgeExpiredRefreshTokens",
			"auth.core.infrastructure.scheduling.RegistrationChallengeCleanupJob.purgeExpiredRegistrationChallenges",
			"auth.core.infrastructure.security.ratelimit.TokenBucketRateLimiter.evictIdleBuckets",
			"brokerage.core.infrastructure.scheduling.AgreementExpiryJob.storeDueExpiries",
			"brokerage.core.infrastructure.scheduling.AgreementLapseJob.storeDueLapses",
			"brokerage.core.infrastructure.scheduling.AgreementStartJob.storeDueStarts",
			"listing.core.infrastructure.scheduling.ListingEvaluationJob.evaluate",
			"property.core.infrastructure.scheduling.LandlordPartyCleanupJob.cleanUp");

	@Test
	void scheduledJobs_sameList() {
		List<String> found = new ClassFileImporter()
				.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("vn.sunvibe").stream()
				.flatMap(type -> type.getMethods().stream())
				.filter(method -> method.isAnnotatedWith(Scheduled.class) || method.isAnnotatedWith(Schedules.class))
				.map(method -> (method.getOwner().getName() + "." + method.getName()).replaceFirst("^vn\\.sunvibe\\.", ""))
				.sorted().toList();

		assertThat(found).isEqualTo(JOBS);
	}
}
