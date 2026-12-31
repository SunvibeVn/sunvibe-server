package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.survey.IntakeSource;
import vn.sunvibe.property.core.application.shared.external.survey.IntakeSourcePort;
import vn.sunvibe.property.core.application.shared.external.survey.SourceStandingFacts;
import vn.sunvibe.property.core.application.shared.external.survey.SourceStandingPort;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorFacts;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorPort;
import vn.sunvibe.property.core.domain.policy.intake.OwnerCheckerPolicy;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Whether a user has worked a lead (property-create intake spec 4.3, D5-7, D5-15). An account that ever confirmed the lead has:
 * nobody checks their own word (paper-owner spec PL-50). Inside a transaction, as the port asks.
 */
@Component
@RequiredArgsConstructor
public class IntakeWork {

    /** Of a lead without a survey that counts. */
    private static final SourceVisitorFacts NO_VISIT = new SourceVisitorFacts(null, null);

    private final IntakeSourcePort sources;
    private final SourceStandingPort standings;
    private final SourceVisitorPort visitors;
    private final IntakeTrailDomainRepository trail;

    public boolean hasWorked(String userId, IntakeLead lead) {
        return OwnerCheckerPolicy.hasWorked(userId, of(lead));
    }

    /** What the work on this lead leaves behind; of its surveys the current one only. */
    OwnerCheckerPolicy.Work of(IntakeLead lead) {
        Optional<IntakeSource> source = sources.currentSource(lead.leadId(), lead.intentCycle());
        return new OwnerCheckerPolicy.Work(lead.assigneeOrNull(), lead.earlierAssignees(),
                source.map(IntakeSource::performedBy).orElse(null), source.map(IntakeSource::recordedBy).orElse(null),
                trail.actorsOfLead(lead.leadId()));
    }

    /**
     * {@link #of} for each of these leads, in their order. However many they are, the statements are those of a few reads for each
     * {@link SetRead#LIMIT} of them. Empty when a survey has no answer: nobody knows its people then.
     */
    Optional<List<OwnerCheckerPolicy.Work>> ofEach(Collection<IntakeLead> leads) {
        Map<String, SourceStandingFacts> surveys = standings.standings(leads.stream()
                .collect(Collectors.toMap(IntakeLead::leadId, IntakeLead::intentCycle)));
        SetRead<String, Set<String>> actors = new SetRead<>(trail::actorsOfLeads);
        SetRead<String, SourceVisitorFacts> visits = new SetRead<>(ids -> visitors.visitors(Set.copyOf(ids)));
        leads.forEach(lead -> {
            actors.name(lead.leadId());
            visits.name(surveys.get(lead.leadId()).revisionIdOrNull());
        });
        List<OwnerCheckerPolicy.Work> each = new ArrayList<>();
        for (IntakeLead lead : leads) {
            String revision = surveys.get(lead.leadId()).revisionIdOrNull();
            SourceVisitorFacts visit = revision == null ? NO_VISIT : visits.find(revision).orElse(null);
            if (visit == null) {
                return Optional.empty();
            }
            each.add(new OwnerCheckerPolicy.Work(lead.assigneeOrNull(), lead.earlierAssignees(), visit.performedBy(),
                    visit.recordedBy(), actors.find(lead.leadId()).orElse(Set.of())));
        }
        return Optional.of(each);
    }
}
