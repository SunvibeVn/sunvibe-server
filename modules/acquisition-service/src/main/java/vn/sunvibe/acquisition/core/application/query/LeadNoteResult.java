package vn.sunvibe.acquisition.core.application.query;

/**
 * Result of adding a note: the history entry and the lead as it is now (with its current version). {@code replayed}
 * when the entry is the one an earlier request with the same idempotency key saved.
 */
public record LeadNoteResult(LeadActivityView activity, OwnerLeadSummary lead, boolean replayed) {
}
