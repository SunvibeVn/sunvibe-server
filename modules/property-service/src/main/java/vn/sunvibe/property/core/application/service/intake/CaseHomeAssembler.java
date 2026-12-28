package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.shared.external.survey.SourceStandingFacts;
import vn.sunvibe.property.core.application.shared.external.survey.SourceStandingPort;
import vn.sunvibe.property.core.application.usecase.intake.InventoryCaseView.EarlierRuling;
import vn.sunvibe.property.core.application.usecase.intake.InventoryCaseView.SurveyedPlace;
import vn.sunvibe.property.core.domain.model.intake.CaseStatus;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.UnitMapping;
import vn.sunvibe.property.core.domain.policy.intake.SurveyedPlacePolicy;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.property.core.domain.repository.IntakeUnitMappingDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.LinkedPlaceRow;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What a manager needs to know of the home that a case names besides its stored row: where its links were surveyed, and what was ruled
 * about it before (property-create intake spec 4.10, SP-7). Each kind of row is read once, however many links there are.
 */
@Component
@RequiredArgsConstructor
class CaseHomeAssembler {

    private static final Comparator<DuplicateCase> AS_DECIDED =
            Comparator.comparing(DuplicateCase::getDecidedAt).thenComparing(DuplicateCase::getId);

    private final InventoryIntakeDomainRepository intakes;
    private final IntakeUnitMappingDomainRepository mappings;
    private final DuplicateCaseDomainRepository cases;
    private final IntakeLeadPort leads;
    private final SourceStandingPort standings;

    /**
     * One entry per link that counts for the asking intake, by intake id.
     *
     * @param unitIds the units of the home
     */
    List<SurveyedPlace> surveyedPlaces(InventoryIntake asking, String propertyId, List<String> unitIds) {
        List<LinkedPlaceRow> links = SurveyedPlacePolicy.links(asking, intakes.findLinkedPlacesOfHomes(List.of(propertyId)));
        if (links.isEmpty()) {
            return List.of();
        }
        List<String> leadIds = links.stream().map(LinkedPlaceRow::leadId).distinct().toList();
        Map<String, IntakeLead> leadById = leads.systemFacts(leadIds);
        Map<String, Integer> cycles = new TreeMap<>();
        leadIds.forEach(leadId -> cycles.put(leadId, leadById.get(leadId).intentCycle()));
        Map<String, SourceStandingFacts> standingByLead = standings.standings(cycles);
        Map<String, List<String>> codesByIntake = mappings.findByUnitIds(unitIds).stream().collect(Collectors.groupingBy(
                UnitMapping::intakeId, Collectors.mapping(UnitMapping::spaceCode, Collectors.toList())));
        List<InventoryIntake> rows = intakes.findByLeadIds(leadIds);
        Map<String, List<InventoryIntake>> rowsByLead = rows.stream().collect(Collectors.groupingBy(InventoryIntake::getLeadId));
        Map<String, InventoryIntake> rowById = byId(rows);
        List<DuplicateCase> casesOfRows = cases.findForIntakes(rowById.keySet());
        return links.stream().map(link -> {
            SourceStandingFacts standing = standingByLead.get(link.leadId());
            return new SurveyedPlace(leadById.get(link.leadId()).leadCode(), link.addressNorm(),
                    codesByIntake.getOrDefault(link.intakeId(), List.of()).stream().sorted().toList(),
                    SurveyedPlacePolicy.atPlace(asking, link), markedWrongAsset(standing, link.sourceChecklistId()),
                    link.sourceChecklistId().equals(standing.revisionIdOrNull()),
                    IntakeEvaluator.ruledOut(rowById.get(link.intakeId()), rowsByLead.get(link.leadId()), laterRows -> casesOfRows));
        }).toList();
    }

    private static boolean markedWrongAsset(SourceStandingFacts standing, String revisionId) {
        return standing.markedRevisions().stream()
                .anyMatch(mark -> mark.revisionId().equals(revisionId) && IntakeEvaluator.WRONG_ASSET.equals(mark.kind()));
    }

    /**
     * The other cases of the asking intake on this selection that name the home, or an intake that completed on it, and were decided
     * before this one was; all of them while this one waits.
     */
    List<EarlierRuling> earlierRulings(DuplicateCase item) {
        List<DuplicateCase> earlier = cases.findForIntake(item.getIntakeId()).stream()
                .filter(other -> !other.getId().equals(item.getId()) && other.getStatus() == CaseStatus.DECIDED
                        && item.getScopeHash().equals(scopeIn(other, item.getIntakeId()))
                        && (item.getDecidedAt() == null || AS_DECIDED.compare(other, item) < 0))
                .sorted(AS_DECIDED).toList();
        Map<String, InventoryIntake> otherIntakes = byId(intakes.findByIds(earlier.stream()
                .filter(other -> !other.onProperty()).map(other -> otherIntake(other, item.getIntakeId())).distinct().toList()));
        return earlier.stream().filter(other -> item.getCandidatePropertyId().equals(other.onProperty()
                        ? other.getCandidatePropertyId() : resultOrNull(otherIntakes.get(otherIntake(other, item.getIntakeId())))))
                .map(other -> new EarlierRuling(other.getId(), other.getSignal().name(), other.getOutcome().name(),
                        other.getDecidedAt())).toList();
    }

    private static String scopeIn(DuplicateCase row, String intakeId) {
        return row.getIntakeId().equals(intakeId) ? row.getScopeHash() : row.getCandidateScopeHash();
    }

    private static String otherIntake(DuplicateCase pair, String intakeId) {
        return pair.getIntakeId().equals(intakeId) ? pair.getCandidateIntakeId() : pair.getIntakeId();
    }

    private static String resultOrNull(InventoryIntake row) {
        return row.getStatus() == IntakeStatus.COMPLETED ? row.getResultPropertyId() : null;
    }

    private static Map<String, InventoryIntake> byId(List<InventoryIntake> rows) {
        return rows.stream().collect(Collectors.toMap(InventoryIntake::getId, Function.identity()));
    }
}
