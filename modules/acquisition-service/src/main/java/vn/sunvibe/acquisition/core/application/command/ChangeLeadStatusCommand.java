package vn.sunvibe.acquisition.core.application.command;

import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus;

import java.time.Instant;

/**
 * Command - ChangeLeadStatusCommand
 * <p>
 * Move a lead to another status, guarded by the version the caller last saw. {@code reason} is needed to close a
 * lead, {@code duplicateOfLeadId} to close it as a duplicate; note and next action time are optional (null when left
 * out), and so is the time the change ends: the one the caller saw, ignored when the lead is closed
 * (acquisition-owner-lead-queue-ui DS-D4). Not both times.
 */
public record ChangeLeadStatusCommand(String leadId, OwnerLeadStatus toStatus, long expectedVersion, String reason,
                                      String duplicateOfLeadId, String note, Instant nextActionAt,
                                      Instant completedNextActionAt) {

    /** Reason and note are staff text: never print them. */
    @Override
    public String toString() {
        return "ChangeLeadStatusCommand[hidden]";
    }
}
