package vn.sunvibe.acquisition.core.application.command;

import java.time.Instant;

/**
 * Command - AddLeadNoteCommand
 * <p>
 * Record a note on a lead, optionally with the time of the next action (null keeps the current one). The idempotency
 * key is null when the client sent none: then a note sent twice is two notes.
 */
public record AddLeadNoteCommand(String leadId, String note, Instant nextActionAt, String idempotencyKey) {

    /** The note is staff text: never print it. */
    @Override
    public String toString() {
        return "AddLeadNoteCommand[hidden]";
    }
}
