package vn.sunvibe.config.web;

import jakarta.persistence.EntityManagerFactory;

import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import vn.sunvibe.shared.web.MediaContentPaths;

/**
 * Open-in-view for every endpoint except those of survey-service, acquisition-service and property-service and the
 * endpoints E05 to E07 add (ADR-012 decision 8: each path pattern is listed in this class, with a test, in the change
 * that adds the endpoint). With {@code spring.jpa.open-in-view=false} this interceptor gives every other endpoint today's
 * behaviour, while an excluded endpoint loads everything it returns inside its own transactions: no EntityManager, and so
 * no pooled connection, is bound outside them, neither while a body is read or checked nor while the answer is written.
 * Turning open-in-view off for the whole server is a separate decision.
 * <p>
 * One path of property-service keeps it: the direct create, {@code POST /api/v1/properties}. It stores the property and
 * then reads it back in a second transaction, and with open-in-view that read answers what the session still holds. Without
 * it the read would answer the row, whose {@code createdAt} is rounded to the microsecond, so the answer would change
 * (SV-173).
 */
@Configuration(proxyBeanMethods = false)
public class OpenInViewExceptMediaContentConfig implements WebMvcConfigurer {

	/** The brokerage agreement eligibility read of a lead (E05-S1 spec S1-D8). */
	static final String BROKERAGE_ELIGIBILITY_PATTERN = "/api/v1/staff/owner-leads/*/brokerage-eligibility";

	/** The brokerage agreement create (E05-S2 spec S2-D13) and the staff agreement list, a GET (E05-S7 spec S7-D11). */
	static final String BROKERAGE_AGREEMENTS_PATTERN = "/api/v1/staff/brokerage-agreements";

	/** The brokerage agreement detail read (E05-S2 spec S2-D13). */
	static final String BROKERAGE_AGREEMENT_PATTERN = "/api/v1/staff/brokerage-agreements/*";

	/**
	 * The brokerage agreement draft write (E05-S3 spec S3-D16). It needs its own pattern: the one of the detail read ends
	 * in one path segment, the agreement id.
	 */
	static final String BROKERAGE_AGREEMENT_DRAFT_PATTERN = "/api/v1/staff/brokerage-agreements/*/draft";

	/** The survey reference of an agreement's draft (E05-S3 spec S3-D16). */
	static final String BROKERAGE_AGREEMENT_SURVEY_TERMS_PATTERN = "/api/v1/staff/brokerage-agreements/*/survey-terms";

	/** The sending of an agreement's draft (E05-S4 spec S4-D12). The pattern of the draft write does not cover it. */
	static final String BROKERAGE_AGREEMENT_SUBMISSION_PATTERN = "/api/v1/staff/brokerage-agreements/*/draft/submission";

	/** The owner's read of their agreements (E05-S5 spec S5-D15). */
	static final String ME_BROKERAGE_AGREEMENTS_PATTERN = "/api/v1/me/brokerage-agreements";

	/** The owner's confirmation of sent versions (E05-S5 spec S5-D15). */
	static final String ME_BROKERAGE_AGREEMENT_CONFIRMATIONS_PATTERN = "/api/v1/me/brokerage-agreements/confirmations";

	/** The owner's rejection of a sent version (E05-S5 spec S5-D15); the staff POST .../draft is covered by the draft pattern. */
	static final String ME_BROKERAGE_AGREEMENT_REJECTION_PATTERN = "/api/v1/me/brokerage-agreements/*/rejection";

	/** The activation of a confirmed version (E05-S6 spec S6-D18). */
	static final String BROKERAGE_AGREEMENT_ACTIVATION_PATTERN = "/api/v1/staff/brokerage-agreements/*/activation";

	/** The refusal of an activation (E05-S6 spec S6-D18). */
	static final String BROKERAGE_AGREEMENT_ACTIVATION_REFUSAL_PATTERN =
			"/api/v1/staff/brokerage-agreements/*/activation-refusal";

	/** The history of an agreement (E05-S7 spec S7-D11). */
	static final String BROKERAGE_AGREEMENT_HISTORY_PATTERN = "/api/v1/staff/brokerage-agreements/*/history";

	/** The suspension of an agreement (E05-S8 spec S8-D15). */
	static final String BROKERAGE_AGREEMENT_SUSPENSION_PATTERN = "/api/v1/staff/brokerage-agreements/*/suspension";

	/** The release of a suspension (E05-S8 spec S8-D15). */
	static final String BROKERAGE_AGREEMENT_SUSPENSION_RELEASE_PATTERN =
			"/api/v1/staff/brokerage-agreements/*/suspension-release";

	/** The termination of an agreement (E05-S8 spec S8-D15). */
	static final String BROKERAGE_AGREEMENT_TERMINATION_PATTERN = "/api/v1/staff/brokerage-agreements/*/termination";

	/** The cancellation of an agreement (E05-S8 spec S8-D15). */
	static final String BROKERAGE_AGREEMENT_CANCELLATION_PATTERN = "/api/v1/staff/brokerage-agreements/*/cancellation";

	/**
	 * The staff record that the owner did not sign the version locked for signing (E05-S11 spec 5.6); the record of the
	 * signed paper, {@code /paper-records}, is on {@link #BROKERAGE_AGREEMENT_PATTERN}.
	 */
	static final String BROKERAGE_AGREEMENT_OWNER_REFUSAL_PATTERN = "/api/v1/staff/brokerage-agreements/*/owner-refusal";

	/** The record of a withdrawal or narrowing of the photo permission (E05-S9b spec S9b-D10). */
	static final String BROKERAGE_AGREEMENT_PHOTO_CONSENT_WITHDRAWALS_PATTERN =
			"/api/v1/staff/brokerage-agreements/*/photo-consent-withdrawals";

	/** The listing create (listing-publish E06-S1 spec E06S1-D11). */
	static final String LISTINGS_PATTERN = "/api/v1/staff/listings";

	/** The listing read (listing-publish E06-S1 spec E06S1-D11); {@code /*} matches one segment only. */
	static final String LISTING_PATTERN = "/api/v1/staff/listings/*";

	/** The listing section of an agreement's page (listing-publish E06-S1 spec E06S1-D11). */
	static final String LISTINGS_BY_AGREEMENT_PATTERN = "/api/v1/staff/listings/by-agreement/*";

	/**
	 * Every sub-resource of one listing: its revisions, their commands and the terms sources (listing-publish E06-S2 spec
	 * E06S2-D16), so a later sub-resource falls under it with a test of its own.
	 */
	static final String LISTING_SUBRESOURCES_PATTERN = "/api/v1/staff/listings/*/**";

	/** The anonymous listing read by its public code (listing-publish E06-S7 spec E06S7-D8). */
	static final String PUBLIC_LISTING_PATTERN = "/api/v1/public/listings/*";

	/** The anonymous list of shown listings (listing-search E07-S13 spec E07S13-D10). */
	static final String PUBLIC_LISTINGS_PATTERN = "/api/v1/public/listings";

	/** The anonymous listing report (listing-detail E07-S2 spec E07S2-D13). */
	static final String PUBLIC_LISTING_REPORTS_PATTERN = "/api/v1/public/listing-reports";

	/** The survey checklists: their saves, commands, reads, review queue and photo list (SV-173). */
	static final String SURVEY_CHECKLISTS_PATTERN = "/api/v1/staff/survey-checklists/**";

	/** The commands of a survey photo (SV-173); its two content streams are excluded by {@link MediaContentPaths} too. */
	static final String SURVEY_MEDIA_PATTERN = "/api/v1/staff/survey-media/**";

	/** The survey list and the commands of an appointment (SV-173). */
	static final String SURVEY_APPOINTMENTS_PATTERN = "/api/v1/staff/survey-appointments/**";

	/**
	 * The survey block of a lead, its bookings, overlaps and resumptions (SV-173): the paths of a lead that begin with
	 * {@code survey}.
	 */
	static final String LEAD_SURVEY_PATTERN = "/api/v1/staff/owner-leads/*/survey*";

	/** The public owner form (SV-173). */
	static final String OWNER_INTAKE_PATTERN = "/api/v1/public/owner-intake-requests";

	/** The list of the owner leads (SV-173). */
	static final String OWNER_LEADS_PATTERN = "/api/v1/staff/owner-leads";

	/** The read of a lead and the bulk assignment, {@code /assignments} (SV-173). */
	static final String OWNER_LEAD_PATTERN = "/api/v1/staff/owner-leads/*";

	/**
	 * The assignment of a lead (SV-173). The sub-paths of a lead are listed one by one, because other modules have some of
	 * them.
	 */
	static final String OWNER_LEAD_ASSIGN_PATTERN = "/api/v1/staff/owner-leads/*/assign";

	/** The status change of a lead (SV-173). */
	static final String OWNER_LEAD_STATUS_CHANGES_PATTERN = "/api/v1/staff/owner-leads/*/status-changes";

	/** The requirement change of a lead (SV-173). */
	static final String OWNER_LEAD_INTENT_CHANGES_PATTERN = "/api/v1/staff/owner-leads/*/intent-changes";

	/** The history of a lead and its notes (SV-173). */
	static final String OWNER_LEAD_ACTIVITIES_PATTERN = "/api/v1/staff/owner-leads/*/activities";

	/** The staff a lead or a ward may be given to (SV-173). */
	static final String OWNER_LEAD_ASSIGNEES_PATTERN = "/api/v1/staff/owner-lead-assignees";

	/** The ward territories: their list and the commands of one ward (SV-173). */
	static final String SALE_TERRITORIES_PATTERN = "/api/v1/staff/sale-territories/**";

	/**
	 * The inventory intake of a lead: its block, commands and reads, the landlord and the checks of paper (SV-173); a later
	 * sub-path falls under it.
	 */
	static final String LEAD_INVENTORY_INTAKE_PATTERN = "/api/v1/staff/owner-leads/*/inventory-intake/**";

	/** The duplicate cases of the inventory intake: their list, one case and its commands (SV-173). */
	static final String INVENTORY_CASES_PATTERN = "/api/v1/staff/inventory-cases/**";

	/** What an owner is asked to confirm, and their answers (SV-173). */
	static final String ME_PROPERTY_CONFIRMATIONS_PATTERN = "/api/v1/me/property-confirmations/**";

	/** The public catalog of provinces and their wards (SV-173). */
	static final String PUBLIC_PROVINCES_PATTERN = "/api/v1/public/provinces/**";

	private final EntityManagerFactory entityManagerFactory;

	public OpenInViewExceptMediaContentConfig(EntityManagerFactory entityManagerFactory) {
		this.entityManagerFactory = entityManagerFactory;
	}

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		OpenEntityManagerInViewInterceptor openInView = new OpenEntityManagerInViewInterceptor();
		if (entityManagerFactory != null) {
			openInView.setEntityManagerFactory(entityManagerFactory);
		}
		registry.addWebRequestInterceptor(openInView)
				.excludePathPatterns(MediaContentPaths.UPLOAD_PATTERN, MediaContentPaths.READ_PATTERN,
						BROKERAGE_ELIGIBILITY_PATTERN, BROKERAGE_AGREEMENTS_PATTERN, BROKERAGE_AGREEMENT_PATTERN,
						BROKERAGE_AGREEMENT_DRAFT_PATTERN, BROKERAGE_AGREEMENT_SURVEY_TERMS_PATTERN,
						BROKERAGE_AGREEMENT_SUBMISSION_PATTERN, ME_BROKERAGE_AGREEMENTS_PATTERN,
						ME_BROKERAGE_AGREEMENT_CONFIRMATIONS_PATTERN, ME_BROKERAGE_AGREEMENT_REJECTION_PATTERN,
						BROKERAGE_AGREEMENT_ACTIVATION_PATTERN, BROKERAGE_AGREEMENT_ACTIVATION_REFUSAL_PATTERN,
						BROKERAGE_AGREEMENT_HISTORY_PATTERN, BROKERAGE_AGREEMENT_SUSPENSION_PATTERN,
						BROKERAGE_AGREEMENT_SUSPENSION_RELEASE_PATTERN, BROKERAGE_AGREEMENT_TERMINATION_PATTERN,
						BROKERAGE_AGREEMENT_CANCELLATION_PATTERN, BROKERAGE_AGREEMENT_OWNER_REFUSAL_PATTERN,
						BROKERAGE_AGREEMENT_PHOTO_CONSENT_WITHDRAWALS_PATTERN,
						LISTINGS_PATTERN, LISTING_PATTERN,
						LISTINGS_BY_AGREEMENT_PATTERN, LISTING_SUBRESOURCES_PATTERN, PUBLIC_LISTING_PATTERN,
						PUBLIC_LISTINGS_PATTERN, PUBLIC_LISTING_REPORTS_PATTERN, SURVEY_CHECKLISTS_PATTERN,
						SURVEY_MEDIA_PATTERN, SURVEY_APPOINTMENTS_PATTERN, LEAD_SURVEY_PATTERN,
						OWNER_INTAKE_PATTERN, OWNER_LEADS_PATTERN, OWNER_LEAD_PATTERN, OWNER_LEAD_ASSIGN_PATTERN,
						OWNER_LEAD_STATUS_CHANGES_PATTERN, OWNER_LEAD_INTENT_CHANGES_PATTERN,
						OWNER_LEAD_ACTIVITIES_PATTERN, OWNER_LEAD_ASSIGNEES_PATTERN, SALE_TERRITORIES_PATTERN,
						LEAD_INVENTORY_INTAKE_PATTERN, INVENTORY_CASES_PATTERN, ME_PROPERTY_CONFIRMATIONS_PATTERN,
						PUBLIC_PROVINCES_PATTERN);
	}
}
