package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.shared.lock.LandlordLockPort;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;

import java.time.Duration;
import java.time.Instant;

/**
 * How often somebody may send a landlord's number (property-create paper-owner spec PL-11, 7.6), and how often a refused
 * checker leaves a row (spec 9.2). An attempt is counted and stored before anything is looked up, so a refused number counts
 * too. Each method runs in its caller's transaction, which is short, holds no other lock and does nothing else.
 */
@Component
@RequiredArgsConstructor
public class LandlordAttemptChecks {

    /** What the log calls the transaction of an access log row that follows a refusal. */
    static final String LOG_ROW = "landlord log row";
    static final String CHECK_DENIED = "PAPER_CHECK_DENIED";
    static final String PHONE_REFUSED = "LANDLORD_PHONE_REFUSED";
    private static final String EVIDENCE_TRIED = "LANDLORD_EVIDENCE_TRIED";
    private static final String CONTACT_TRIED = "LANDLORD_CONTACT_TRIED";
    private static final int MAX_ON_LEAD = 10;
    private static final Duration LEAD_WINDOW = Duration.ofHours(24);
    private static final int MAX_OF_USER = 30;
    private static final Duration USER_WINDOW = Duration.ofMinutes(60);
    private static final Duration ONE_ROW_FOR = Duration.ofMinutes(60);

    private final LandlordLockPort locks;
    private final IntakeTrailDomainRepository trail;

    /** Stores an attempt to record evidence on this lead, or refuses it and stores nothing. */
    public void requireWithinLimits(String userId, String leadId, Instant now) {
        locks.lockAttemptsOf(userId);
        if (trail.evidenceAttemptsOnLead(leadId, now.minus(LEAD_WINDOW)) >= MAX_ON_LEAD || overUserLimit(userId, now)) {
            throw new IntakeRefusedException(IntakeError.LANDLORD_EVIDENCE_LIMIT);
        }
        trail.recordLandlordAccess(userId, leadId, null, null, EVIDENCE_TRIED, now);
    }

    /**
     * Stores an attempt to change the contact of this lead's landlord, or refuses it and stores nothing. It counts with the
     * user's evidence and never for the lead, so a manager's errors keep no assignee from recording.
     */
    void requireUserWithinLimit(String userId, String leadId, Instant now) {
        locks.lockAttemptsOf(userId);
        if (overUserLimit(userId, now)) {
            throw new IntakeRefusedException(IntakeError.LANDLORD_EVIDENCE_LIMIT);
        }
        trail.recordLandlordAccess(userId, leadId, null, null, CONTACT_TRIED, now);
    }

    private boolean overUserLimit(String userId, Instant now) {
        return trail.attemptsOfUser(userId, now.minus(USER_WINDOW)) >= MAX_OF_USER;
    }

    /** Somebody who may not check this evidence tried to, on whichever path: one row per user, lead and hour. */
    void logDenial(String userId, String leadId, OwnerProof evidence, Instant now) {
        logDenial(userId, leadId, evidence.getIntakeId(), evidence.owner().id(), now);
    }

    /** The same for an answer about the owners of a case, whose waiting intake can stand on an account's confirmation. */
    void logDenial(String userId, String leadId, String intakeId, String partyIdOrNull, Instant now) {
        locks.lockAttemptsOf(userId);
        if (!trail.deniedSince(userId, leadId, now.minus(ONE_ROW_FOR))) {
            trail.recordLandlordAccess(userId, leadId, intakeId, partyIdOrNull, CHECK_DENIED, now);
        }
    }

    /** An acceptance or a completion met a landlord's phone that is a staff phone by now: one row per user, lead and hour. */
    void logRefusedPhone(String userId, String leadId, OwnerProof evidence, Instant now) {
        locks.lockAttemptsOf(userId);
        if (!trail.acceptedPhoneRefusedSince(userId, leadId, now.minus(ONE_ROW_FOR))) {
            trail.recordLandlordAccess(userId, leadId, evidence.getIntakeId(), evidence.owner().id(), PHONE_REFUSED, now);
        }
    }
}
