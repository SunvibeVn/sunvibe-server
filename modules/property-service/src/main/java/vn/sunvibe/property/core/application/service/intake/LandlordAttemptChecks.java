package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.shared.lock.LandlordLockPort;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;

import java.time.Duration;
import java.time.Instant;

/**
 * How often somebody may send a landlord's number (property-create paper-owner spec PL-11, 7.6). An attempt is counted and
 * stored before anything is looked up, so a refused number counts too. It runs in its caller's transaction, which is short, is
 * committed before the command starts, and does nothing else.
 */
@Component
@RequiredArgsConstructor
public class LandlordAttemptChecks {

    private static final String EVIDENCE_TRIED = "LANDLORD_EVIDENCE_TRIED";
    private static final int MAX_ON_LEAD = 10;
    private static final Duration LEAD_WINDOW = Duration.ofHours(24);
    private static final int MAX_OF_USER = 30;
    private static final Duration USER_WINDOW = Duration.ofMinutes(60);

    private final LandlordLockPort locks;
    private final IntakeTrailDomainRepository trail;

    /** Stores an attempt to record evidence on this lead, or refuses it and stores nothing. */
    public void requireWithinLimits(String userId, String leadId, Instant now) {
        locks.lockAttemptsOf(userId);
        if (trail.evidenceAttemptsOnLead(leadId, now.minus(LEAD_WINDOW)) >= MAX_ON_LEAD
                || trail.attemptsOfUser(userId, now.minus(USER_WINDOW)) >= MAX_OF_USER) {
            throw new IntakeRefusedException(IntakeError.LANDLORD_EVIDENCE_LIMIT);
        }
        trail.recordLandlordAccess(userId, leadId, null, null, EVIDENCE_TRIED, now);
    }
}
