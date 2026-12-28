package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;

import java.util.List;

/**
 * The decided cases in which a manager has to say whether two owners are one person (property-create paper-owner spec PL-39):
 * a statement narrows them, and the rule of a single case decides about each.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class CaseAnswerDueAssembler {

    private final DuplicateCaseDomainRepository cases;
    private final IntakeEvaluator evaluator;
    private final CaseListReads reads;

    /** @param limit how many candidates are read, the longest waiting first; a line in the log says when there may be more */
    List<DuplicateCase> due(int limit) {
        List<DuplicateCase> candidates = cases.findAnswerDueCandidates(
                IntakeCommandSupport.today(IntakeCommandSupport.now()), limit);
        if (candidates.size() >= limit) {
            log.warn("The list of cases that wait for an answer about their owners read its limit of {} candidates", limit);
        }
        return reads.keep(candidates, evaluator::answerDue);
    }
}
