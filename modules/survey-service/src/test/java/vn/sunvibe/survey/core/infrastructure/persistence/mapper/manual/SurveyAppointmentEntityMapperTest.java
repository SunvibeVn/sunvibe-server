package vn.sunvibe.survey.core.infrastructure.persistence.mapper.manual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static vn.sunvibe.survey.core.testsupport.StoredColumns.expected;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import vn.sunvibe.survey.core.domain.model.appointment.AppointmentDetails;
import vn.sunvibe.survey.core.domain.model.appointment.AppointmentKind;
import vn.sunvibe.survey.core.domain.model.appointment.AppointmentStatus;
import vn.sunvibe.survey.core.domain.model.appointment.Basis;
import vn.sunvibe.survey.core.domain.model.appointment.CancelReason;
import vn.sunvibe.survey.core.domain.model.appointment.Cancellation;
import vn.sunvibe.survey.core.domain.model.appointment.Confirmation;
import vn.sunvibe.survey.core.domain.model.appointment.ConfirmationCause;
import vn.sunvibe.survey.core.domain.model.appointment.ConfirmationState;
import vn.sunvibe.survey.core.domain.model.appointment.Coordinates;
import vn.sunvibe.survey.core.domain.model.appointment.LeadLocationSnapshot;
import vn.sunvibe.survey.core.domain.model.appointment.MeetingLocation;
import vn.sunvibe.survey.core.domain.model.appointment.SurveyAppointment;
import vn.sunvibe.survey.core.domain.model.appointment.SurveyAppointmentId;
import vn.sunvibe.survey.core.domain.model.appointment.SurveyIntent;
import vn.sunvibe.survey.core.domain.model.appointment.VisitRecord;
import vn.sunvibe.survey.core.domain.model.appointment.VisitRecordKind;
import vn.sunvibe.survey.core.testsupport.StoredColumns;

/**
 * A stored survey appointment keeps every value in its own field through the row and back (cleanup spec A-5, SV-169):
 * each parameter of {@link SurveyAppointment#load} gets a value no other parameter has, so two arguments swapped in the
 * mapper or in {@code load} fail here. A visit and a cancellation each belong to one status, so the cancellation makes a
 * second trip. Revisions and events are rows of the history adapter; this mapper passes them through.
 */
class SurveyAppointmentEntityMapperTest {

    private static final String ID = "01JA0000000000000000000001";
    private static final String PREVIOUS_ID = "01JA0000000000000000000002";

    private final SurveyAppointmentEntityMapper mapper = new SurveyAppointmentEntityMapper();

    @Test
    void load_everyFieldDistinct_survivesTheMapperRoundTrip() {
        SurveyAppointment back = roundTrip(appointment(AppointmentStatus.VISITED, visit(), null));

        assertEquals(ID, back.getId().getValue());
        assertEquals("lead-1", back.getLeadId());
        assertEquals(2, back.getAppointmentNo());
        assertEquals(AppointmentKind.RESURVEY, back.getKind());
        assertEquals(PREVIOUS_ID, back.getPreviousVisitId().getValue());
        assertEquals("resurvey-1", back.getResurveyReason());
        assertEquals(SurveyIntent.LONG_TERM_RENT, back.getIntent());
        assertEquals(3, back.getIntentCycle());
        assertEquals(AppointmentStatus.VISITED, back.getStatus());
        assertEquals(new AppointmentDetails(at(1), 45, new MeetingLocation("meeting-1", "48", "province-1", "20194",
                "ward-1", new Coordinates(new BigDecimal("16.050001"), new BigDecimal("108.200001"))), "access-1",
                "contact-1", "role-1"), back.getDetails());
        assertEquals(4, back.getCurrentRevisionNo());
        assertEquals(new LeadLocationSnapshot("lead-address-1", "49", "province-2", "20195", "ward-2",
                new Coordinates(new BigDecimal("16.060002"), new BigDecimal("108.210002"))), back.getLeadLocation());
        assertEquals("location-1", back.getLocationReason());
        assertEquals("surveyor-1", back.getSurveyorUserId());
        assertEquals(new Confirmation(ConfirmationState.UNCONFIRMED, ConfirmationCause.TIME_CHANGED, true,
                "confirmer-1", at(2), "confirm-1"), back.getConfirmation());
        assertEquals(new VisitRecord(VisitRecordKind.PROXY, "performer-1", at(5), 5, "visit-1", "recorder-1", at(6),
                "proxy-1", new Basis(LocalDate.of(2026, 11, 4), "basis-1")), back.getVisit());
        assertEquals("creator-1", back.getCreatedBy());
        assertEquals(at(3), back.getCreatedAt());
        assertEquals(at(4), back.getUpdatedAt());
        assertEquals(6L, back.getVersion());

        Cancellation cancellation = new Cancellation(CancelReason.NO_ACCESS, "cancel-1", "canceller-1", at(7));
        assertEquals(new Cancellation(CancelReason.NO_ACCESS, "cancel-1", "canceller-1", at(7)),
                roundTrip(appointment(AppointmentStatus.CANCELLED, null, cancellation)).getCancellation());
    }

    /** A round trip does not notice two columns that both ways swap (SV-280). */
    @Test
    void toEntity_everyFieldDistinct_writesEachColumnItsOwnValue() {
        Map<String, Object> visited = expected("id", ID, "lead_id", "lead-1", "appointment_no", 2, "kind",
                AppointmentKind.RESURVEY, "previous_visit_id", PREVIOUS_ID, "resurvey_reason", "resurvey-1", "intent",
                SurveyIntent.LONG_TERM_RENT, "intent_cycle", 3, "status", AppointmentStatus.VISITED, "start_at", at(1),
                "duration_minutes", 45, "meeting_address", "meeting-1", "meeting_province_code", "48",
                "meeting_province_name", "province-1", "meeting_ward_code", "20194", "meeting_ward_name", "ward-1",
                "meeting_latitude", new BigDecimal("16.050001"), "meeting_longitude", new BigDecimal("108.200001"),
                "access_note", "access-1", "on_site_contact_name", "contact-1", "on_site_contact_role", "role-1",
                "current_revision_no", 4, "lead_address_detail", "lead-address-1", "lead_province_code", "49",
                "lead_province_name", "province-2", "lead_ward_code", "20195", "lead_ward_name", "ward-2",
                "lead_latitude", new BigDecimal("16.060002"), "lead_longitude", new BigDecimal("108.210002"),
                "location_reason", "location-1", "surveyor_user_id", "surveyor-1", "confirmation_state",
                ConfirmationState.UNCONFIRMED, "confirmation_cause", ConfirmationCause.TIME_CHANGED, "ever_confirmed",
                true, "confirmation_changed_by", "confirmer-1", "confirmation_changed_at", at(2), "confirmation_note",
                "confirm-1", "visit_record_kind", VisitRecordKind.PROXY, "performed_by", "performer-1", "arrived_at",
                at(5), "visit_revision_no", 5, "visit_note", "visit-1", "visit_recorded_by", "recorder-1",
                "visit_recorded_at", at(6), "proxy_reason", "proxy-1", "basis_confirmed_on", LocalDate.of(2026, 11, 4),
                "basis_text", "basis-1", "created_by", "creator-1", "created_at", at(3), "updated_at", at(4), "version",
                6L);

        assertEquals(visited, StoredColumns.of(mapper.toEntity(appointment(AppointmentStatus.VISITED, visit(), null))));

        Map<String, Object> cancelled = StoredColumns.of(mapper.toEntity(appointment(AppointmentStatus.CANCELLED, null,
                new Cancellation(CancelReason.NO_ACCESS, "cancel-1", "canceller-1", at(7)))));
        assertEquals(expected("cancel_reason", CancelReason.NO_ACCESS, "cancel_description", "cancel-1", "cancelled_by",
                "canceller-1", "cancelled_at", at(7), "status", AppointmentStatus.CANCELLED), difference(cancelled, visited));
    }

    /** The columns that are new or have another value. */
    private static Map<String, Object> difference(Map<String, Object> columns, Map<String, Object> before) {
        Map<String, Object> changed = new TreeMap<>(columns);
        changed.entrySet().removeAll(before.entrySet());
        return changed;
    }

    private static SurveyAppointment appointment(AppointmentStatus status, VisitRecord visit,
                                                 Cancellation cancellation) {
        return SurveyAppointment.load(SurveyAppointmentId.of(ID), "lead-1", 2, AppointmentKind.RESURVEY,
                SurveyAppointmentId.of(PREVIOUS_ID), "resurvey-1", SurveyIntent.LONG_TERM_RENT, 3, status,
                new AppointmentDetails(at(1), 45, new MeetingLocation("meeting-1", "48", "province-1", "20194",
                        "ward-1", new Coordinates(new BigDecimal("16.050001"), new BigDecimal("108.200001"))),
                        "access-1", "contact-1", "role-1"),
                4,
                new LeadLocationSnapshot("lead-address-1", "49", "province-2", "20195", "ward-2",
                        new Coordinates(new BigDecimal("16.060002"), new BigDecimal("108.210002"))),
                "location-1", "surveyor-1",
                new Confirmation(ConfirmationState.UNCONFIRMED, ConfirmationCause.TIME_CHANGED, true, "confirmer-1",
                        at(2), "confirm-1"),
                visit, cancellation, "creator-1", at(3), at(4), 6L, List.of(), List.of());
    }

    private static VisitRecord visit() {
        return new VisitRecord(VisitRecordKind.PROXY, "performer-1", at(5), 5, "visit-1", "recorder-1", at(6),
                "proxy-1", new Basis(LocalDate.of(2026, 11, 4), "basis-1"));
    }

    private SurveyAppointment roundTrip(SurveyAppointment appointment) {
        return mapper.toDomain(mapper.toEntity(appointment), appointment.getRevisions(), appointment.getEvents());
    }

    private static Instant at(int minute) {
        return Instant.parse("2026-11-01T01:00:00Z").plusSeconds(60L * minute);
    }
}
