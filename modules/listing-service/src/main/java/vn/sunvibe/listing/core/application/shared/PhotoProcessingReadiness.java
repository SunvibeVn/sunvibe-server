package vn.sunvibe.listing.core.application.shared;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import vn.sunvibe.media.common.ProbeResult;

import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;

/**
 * The gate before a photo job is claimed (listing-publish E06-S12 spec 5.6): it is open while the scanner and the
 * processor both passed their probe within the last 5 minutes. A probe that fails closes it for 15 seconds, so an outage
 * uses up no attempt of a photo. Kept in memory, per instance: it writes no row and pauses no intake. That is
 * {@link PhotoHealthProbes}, which drops the pass here when a probe of its own does not pass.
 *
 * <p>One thread calls it. Its methods are synchronized all the same, so that its state does not depend on which thread
 * that is.
 */
@Component
public class PhotoProcessingReadiness {

    private static final Logger log = LoggerFactory.getLogger(PhotoProcessingReadiness.class);

    private static final Duration PASS_VALID = Duration.ofMinutes(5);
    private static final Duration RETRY_AFTER = Duration.ofSeconds(15);
    private static final Duration ERROR_AFTER = Duration.ofMinutes(5);

    private final ListingPhotoClients clients;

    private Instant passedAtOrNull;
    private Instant nextProbeOrNull;
    private Instant closedSinceOrNull;
    private boolean errorLogged;

    public PhotoProcessingReadiness(ListingPhotoClients clients) {
        this.clients = clients;
    }

    /** Whether a job may be claimed now. It probes only when the last pass is no longer fresh; ask it with a job due. */
    public synchronized boolean open(Instant now) {
        if (!clients.canProcess()) {
            return false;
        }
        if (passedAtOrNull != null && now.isBefore(passedAtOrNull.plus(PASS_VALID))) {
            return true;
        }
        if (nextProbeOrNull != null && now.isBefore(nextProbeOrNull)) {
            return false;
        }
        boolean passed = passes("scanner", () -> clients.scanner().probe(now), now)
                && passes("processor", () -> clients.normalizer().probe(), now);
        if (passed) {
            markOpen(now);
        }
        return passed;
    }

    /** The scanner or the processor failed a run: the next claim probes first. */
    public synchronized void dropPass() {
        passedAtOrNull = null;
    }

    private boolean passes(String name, Supplier<ProbeResult> probe, Instant now) {
        String answer;
        try {
            ProbeResult result = probe.get();
            if (result == ProbeResult.PASSED) {
                return true;
            }
            answer = String.valueOf(result);
        } catch (RuntimeException e) {
            // a client that breaks is a client that does not work: the gate closes and tries again
            answer = e.getClass().getSimpleName();
        }
        markClosed(name, answer, now);
        return false;
    }

    private void markOpen(Instant now) {
        passedAtOrNull = now;
        nextProbeOrNull = null;
        if (closedSinceOrNull != null) {
            log.info("The processing of listing photos goes on after {} s", Duration.between(closedSinceOrNull, now)
                    .toSeconds());
            closedSinceOrNull = null;
            errorLogged = false;
        }
    }

    private void markClosed(String name, String answer, Instant now) {
        passedAtOrNull = null;
        nextProbeOrNull = now.plus(RETRY_AFTER);
        if (closedSinceOrNull == null) {
            closedSinceOrNull = now;
            log.warn("The processing of listing photos waits: the {} did not pass its probe ({})", name, answer);
        } else if (!errorLogged && !now.isBefore(closedSinceOrNull.plus(ERROR_AFTER))) {
            errorLogged = true;
            log.error("The processing of listing photos has waited since {}: the {} does not pass its probe ({})",
                    closedSinceOrNull, name, answer);
        }
    }
}
