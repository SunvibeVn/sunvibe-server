package vn.sunvibe.acquisition.core.application.command;

import java.time.Instant;

/**
 * Command - AddLeadNoteCommand
 * <p>
 * Record a note on a lead, optionally with the time of the next action (null keeps the current one), or with the time
 * the note ends: the one the caller saw, so the lead keeps another one it has by now (acquisition-owner-lead-queue-ui
 * DS-D4). Not both. The idempotency key is null when the client sent none: then a note sent twice is two notes.
 */
public record AddLeadNoteCommand(String leadId, String note, Instant nextActionAt, Instant completedNextActionAt,
                                 String idempotencyKey) {

    /** The note is staff text: never print it. */
    @Override
    public String toString() {
        return "AddLeadNoteCommand[hidden]";
    }
}
