package vn.sunvibe.property.core.application.shared.external.lead;

import java.util.Optional;

/**
 * Whether the caller sees a lead and who works it, owned by acquisition-service; the adapter lives in the app module
 * (ADR-009). A command asks it before it takes a lock (property-create paper-owner spec 6.2).
 */
public interface LeadVisibilityPort {

    /**
     * Present when the caller sees the lead. No lock and no entity: a command asks again under its locks, through
     * {@link IntakeLeadPort#findVisibleForUpdate}. Empty says one thing for a lead of somebody else, an unknown one and an
     * id that is no lead id. A failing read reaches the caller as its exception, before anything is written.
     */
    Optional<LeadVisibilityFacts> facts(String leadId, IntakeViewer actor);
}
