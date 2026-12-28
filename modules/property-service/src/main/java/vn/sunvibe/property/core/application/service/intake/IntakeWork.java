package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.survey.IntakeSource;
import vn.sunvibe.property.core.application.shared.external.survey.IntakeSourcePort;
import vn.sunvibe.property.core.domain.policy.intake.OwnerCheckerPolicy;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Whether a user has worked a lead (property-create intake spec 4.3, D5-7, D5-15). Inside a transaction, as the port asks. */
@Component
@RequiredArgsConstructor
public class IntakeWork {

    private final IntakeSourcePort sources;
    private final IntakeTrailDomainRepository trail;

    public boolean hasWorked(String userId, IntakeLead lead) {
        return OwnerCheckerPolicy.hasWorked(userId, of(lead));
    }

    /** What the work on this lead leaves behind; of its surveys the current one only. */
    OwnerCheckerPolicy.Work of(IntakeLead lead) {
        return of(lead, trail.actorsOfLead(lead.leadId()));
    }

    /**
     * {@link #of} for each of these leads: who acted on them is one read for up to {@link SetRead#LIMIT} leads, the survey one for
     * each lead.
     */
    List<OwnerCheckerPolicy.Work> ofEach(Collection<IntakeLead> leads) {
        SetRead<String, Set<String>> actors = new SetRead<>(trail::actorsOfLeads);
        leads.forEach(lead -> actors.name(lead.leadId()));
        return leads.stream().map(lead -> of(lead, actors.find(lead.leadId()).orElse(Set.of()))).toList();
    }

    private OwnerCheckerPolicy.Work of(IntakeLead lead, Set<String> actors) {
        Optional<IntakeSource> source = sources.currentSource(lead.leadId(), lead.intentCycle());
        return new OwnerCheckerPolicy.Work(lead.assigneeOrNull(), lead.earlierAssignees(),
                source.map(IntakeSource::performedBy).orElse(null), source.map(IntakeSource::recordedBy).orElse(null),
                actors);
    }
}
