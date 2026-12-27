package vn.sunvibe.acquisition.core.infrastructure.persistence.mapper.manual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static vn.sunvibe.shared.testsupport.StoredColumns.expected;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivity;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivityType;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus;
import vn.sunvibe.acquisition.core.infrastructure.persistence.entity.OwnerLeadActivityEntity;
import vn.sunvibe.shared.testsupport.StoredColumns;

/**
 * A stored lead activity keeps every value in its own field through the row and back (cleanup spec A-5, SV-169):
 * each parameter of {@link OwnerLeadActivity#load} gets a value no other parameter has, so two arguments swapped in
 * the mapper or in {@code load} fail here.
 */
class OwnerLeadActivityEntityMapperTest {

    private final OwnerLeadActivityEntityMapper mapper = new OwnerLeadActivityEntityMapper();

    @Test
    void load_everyFieldDistinct_survivesTheMapperRoundTrip() {
        OwnerLeadActivity stored = OwnerLeadActivity.load(201L, OwnerLeadId.of("lead-1"),
                OwnerLeadActivityType.REASSIGNED, "actor-1", OwnerLeadStatus.CONTACTED,
                OwnerLeadStatus.SURVEY_SCHEDULED, "from-1", "to-1", "note-1", at(1), null, at(2), "ref-1",
                7, "detail-1");

        OwnerLeadActivity back = mapper.toDomain(mapper.toEntity(stored));

        assertEquals(201L, back.getId());
        assertEquals("lead-1", back.getLeadId().getValue());
        assertEquals(OwnerLeadActivityType.REASSIGNED, back.getType());
        assertEquals("actor-1", back.getActorUserId());
        assertEquals(OwnerLeadStatus.CONTACTED, back.getFromStatus());
        assertEquals(OwnerLeadStatus.SURVEY_SCHEDULED, back.getToStatus());
        assertEquals("from-1", back.getFromAssigneeId());
        assertEquals("to-1", back.getToAssigneeId());
        assertEquals("note-1", back.getNote());
        assertEquals(at(1), back.getNextActionAt());
        assertEquals(at(2), back.getOccurredAt());
        assertEquals("ref-1", back.getReferenceId());
        assertEquals(7, back.getReferenceNo());
        assertEquals("detail-1", back.getReferenceDetail());
    }

    /** A round trip does not notice two columns that both ways swap (SV-280). */
    @Test
    void toEntity_everyFieldDistinct_writesEachColumnItsOwnValue() {
        OwnerLeadActivity stored = OwnerLeadActivity.load(201L, OwnerLeadId.of("lead-1"),
                OwnerLeadActivityType.REASSIGNED, "actor-1", OwnerLeadStatus.CONTACTED,
                OwnerLeadStatus.SURVEY_SCHEDULED, "from-1", "to-1", "note-1", at(1), at(3), at(2), "ref-1",
                7, "detail-1");

        assertEquals(expected("id", 201L, "lead_id", "lead-1", "type", OwnerLeadActivityType.REASSIGNED,
                "actor_user_id", "actor-1", "from_status", OwnerLeadStatus.CONTACTED,
                "to_status", OwnerLeadStatus.SURVEY_SCHEDULED, "from_assignee_id", "from-1", "to_assignee_id", "to-1",
                "note", "note-1", "next_action_at", at(1), "completed_next_action_at", at(3), "occurred_at", at(2),
                "reference_id", "ref-1", "reference_no", 7, "reference_detail", "detail-1"),
                StoredColumns.of(mapper.toEntity(stored)));
    }

    /** acquisition-owner-lead-queue-ui DS-D4: the ended call-back beside the one the entry set. */
    @Test
    void mapper_endedTime_goesBothWays() {
        OwnerLeadActivity stored = OwnerLeadActivity.load(202L, OwnerLeadId.of("lead-1"),
                OwnerLeadActivityType.NOTE_ADDED, "actor-1", null, null, null, null, "note-1", at(1), at(3), at(2),
                null, null, null);

        OwnerLeadActivityEntity row = mapper.toEntity(stored);
        OwnerLeadActivity back = mapper.toDomain(row);

        assertEquals(at(3), row.getCompletedNextActionAt());
        assertEquals(at(3), back.getCompletedNextActionAt());
        assertEquals(at(1), back.getNextActionAt());
        assertEquals(at(2), back.getOccurredAt());
    }

    private static Instant at(int minute) {
        return Instant.parse("2026-11-01T01:00:00Z").plusSeconds(60L * minute);
    }
}
