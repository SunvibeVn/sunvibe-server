package vn.sunvibe.acquisition.core.presentation.converter;

import org.springframework.stereotype.Component;
import vn.sunvibe.acquisition.core.application.command.AddLeadNoteCommand;
import vn.sunvibe.acquisition.core.application.command.AssignLeadCommand;
import vn.sunvibe.acquisition.core.application.command.AssignLeadsCommand;
import vn.sunvibe.acquisition.core.application.command.ChangeLeadIntentCommand;
import vn.sunvibe.acquisition.core.application.command.ChangeLeadStatusCommand;
import vn.sunvibe.acquisition.core.domain.exception.InvalidIntakeValueException;
import vn.sunvibe.acquisition.core.domain.model.lead.AskingPrice;
import vn.sunvibe.acquisition.core.domain.model.lead.ConfirmationBasis;
import vn.sunvibe.acquisition.core.presentation.dto.request.AddLeadNoteRequest;
import vn.sunvibe.acquisition.core.presentation.dto.request.AssignLeadRequest;
import vn.sunvibe.acquisition.core.presentation.dto.request.AssignLeadsRequest;
import vn.sunvibe.acquisition.core.presentation.dto.request.ChangeLeadIntentRequest;
import vn.sunvibe.acquisition.core.presentation.dto.request.ChangeLeadStatusRequest;

import java.util.Optional;

/**
 * Converter - OwnerLeadRequestConverter
 * <p>
 * Staff lead request DTOs -> commands. The version was validated as present, so it is unboxed here.
 */
@Component
public class OwnerLeadRequestConverter {

    public AssignLeadCommand toCommand(String leadId, AssignLeadRequest request) {
        return new AssignLeadCommand(leadId, request.assigneeUserId(), request.expectedVersion(), request.note());
    }

    /**
     * The items were validated as present with a version, so the version is unboxed here; the command refuses a lead
     * that is sent twice (acquisition-owner-lead-bulk-assign D-4).
     */
    public AssignLeadsCommand toCommand(AssignLeadsRequest request) {
        return new AssignLeadsCommand(request.assigneeUserId(), request.note(), request.leads().stream()
                .map(lead -> new AssignLeadsCommand.LeadInput(lead.leadId(), lead.expectedVersion()))
                .toList());
    }

    public ChangeLeadStatusCommand toCommand(String leadId, ChangeLeadStatusRequest request) {
        return new ChangeLeadStatusCommand(leadId, request.toStatus(), request.expectedVersion(), request.reason(),
                request.duplicateOfLeadId(), request.note(), request.nextActionAt(), request.completedNextActionAt());
    }

    public AddLeadNoteCommand toCommand(String leadId, AddLeadNoteRequest request, String idempotencyKeyOrNull) {
        return new AddLeadNoteCommand(leadId, request.note(), request.nextActionAt(), request.completedNextActionAt(),
                idempotencyKeyOrNull);
    }

    /**
     * A sent price is checked against the new intent here, as the intake form does (amount, VND, the intent's unit:
     * field {@code askingPrice.*}); the amount, when present, was validated as a whole number of at most 15 digits.
     */
    public ChangeLeadIntentCommand toCommand(String leadId, ChangeLeadIntentRequest request) {
        Optional<AskingPrice> price = request.askingPrice().map(p -> {
            if (p.amount() == null) {
                throw new InvalidIntakeValueException("askingPrice.amount", "Asking price amount is required.");
            }
            return AskingPrice.of(p.amount().longValueExact(), p.currency(), p.unit(), request.newIntent());
        });
        return new ChangeLeadIntentCommand(leadId, request.expectedVersion(), request.newIntent(), price,
                request.reason(), new ConfirmationBasis(request.basis().confirmedOn(), request.basis().text()));
    }
}
