package vn.sunvibe.property.core.application.usecase.intake;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

/** Use Case - the manager's duplicate cases (property-create intake spec 4.10, 7.2). Nobody who worked either side reads one. */
public interface InventoryCaseUseCase {

    /** @param statusOrNull OPEN when null, DECIDED, or ANSWER_DUE: the decided ones that wait for an answer about their owners */
    CasePage list(IntakeActor actor, String statusOrNull, int page, int size);

    InventoryCaseView read(String caseId, IntakeActor actor);

    /**
     * @param ownerAnswerOrNull whether the two owners are one person; needed exactly where a SAME_ASSET decision meets two
     *                          different owners of whom one is a landlord record (property-create paper-owner spec 4.10)
     */
    InventoryCaseView decide(String caseId, IntakeActor actor, String outcome, String proceedingIntakeIdOrNull, String basis,
                             String ownerAnswerOrNull, Long expectedVersion);

    /** {@code totalElements} counts after the filter of who worked a side (property-create intake spec 4.3). */
    @Schema(name = "InventoryCasePage")
    record CasePage(List<CaseItem> items, int page, int size, long totalElements) {
    }

    @Schema(name = "InventoryCaseItem")
    record CaseItem(String caseId, String leadCode, String wardName, Instant createdAt,
                    @Schema(description = "A manager has to say whether the two owners are one person; never on an open case")
                    boolean ownerAnswerDue) {
    }
}
