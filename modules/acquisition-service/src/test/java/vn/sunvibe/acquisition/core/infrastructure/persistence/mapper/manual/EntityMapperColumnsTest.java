package vn.sunvibe.acquisition.core.infrastructure.persistence.mapper.manual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static vn.sunvibe.shared.testsupport.StoredColumns.expected;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.core.domain.model.consent.ConsentChannel;
import vn.sunvibe.acquisition.core.domain.model.consent.ConsentPurpose;
import vn.sunvibe.acquisition.core.domain.model.consent.ConsentRecord;
import vn.sunvibe.acquisition.core.domain.model.consent.ConsentRecordId;
import vn.sunvibe.acquisition.core.domain.model.idempotency.IdempotencyRecord;
import vn.sunvibe.acquisition.core.domain.model.idempotency.NoteIdempotencyRecord;
import vn.sunvibe.acquisition.core.domain.model.lead.AskingPrice;
import vn.sunvibe.acquisition.core.domain.model.lead.ConfirmationBasis;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadIntent;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadIntentChange;
import vn.sunvibe.acquisition.core.domain.model.lead.PriceUnit;
import vn.sunvibe.acquisition.core.domain.model.log.OwnerLeadAccessLog;
import vn.sunvibe.acquisition.core.domain.model.notice.WorkNoticeState;
import vn.sunvibe.acquisition.core.domain.model.territory.SaleTerritory;
import vn.sunvibe.acquisition.core.domain.model.territory.SaleTerritoryChange;
import vn.sunvibe.acquisition.core.infrastructure.persistence.entity.SaleTerritoryEntity;
import vn.sunvibe.shared.testsupport.StoredColumns;

/**
 * The mappers without a test of their own, column by column (SV-280): each value is one no other column has, so two
 * columns swapped fail here, also when the way out and the way back swap the same two. {@link OwnerLeadEntityMapperTest}
 * and {@link OwnerLeadActivityEntityMapperTest} hold the other two mappers.
 */
class EntityMapperColumnsTest {

    @Test
    void consentRecord_keepsEachColumn() {
        var mapper = new ConsentRecordEntityMapper();

        assertColumns(expected("id", "consent-1", "notice_version", "notice-1",
                "purpose", ConsentPurpose.OWNER_INTAKE_CONTACT, "channel", ConsentChannel.WEB, "ip_hash", "ip-1",
                "user_agent_hash", "agent-1", "accepted_at", at(1)),
                ConsentRecord.load(ConsentRecordId.of("consent-1"), "notice-1", ConsentPurpose.OWNER_INTAKE_CONTACT,
                        ConsentChannel.WEB, "ip-1", "agent-1", at(1)),
                mapper::toEntity, mapper::toDomain);
    }

    @Test
    void duplicateCandidate_writesEachColumnItsOwnValue() {
        assertEquals(expected("lead_id", "lead-1", "candidate_lead_id", "lead-2", "detected_at", at(1)),
                StoredColumns.of(new DuplicateCandidateEntityMapper().toEntity(OwnerLeadId.of("lead-1"),
                        OwnerLeadId.of("lead-2"), at(1))));
    }

    @Test
    void intakeIdempotencyKey_keepsEachColumn() {
        var mapper = new IdempotencyKeyEntityMapper();

        assertColumns(expected("idempotency_key", "key-1", "request_hash", "hash-1", "lead_id", "lead-1",
                "created_at", at(1)),
                new IdempotencyRecord("key-1", "hash-1", OwnerLeadId.of("lead-1"), at(1)),
                mapper::toEntity, mapper::toDomain);
    }

    @Test
    void noteIdempotencyKey_keepsEachColumn() {
        var mapper = new NoteIdempotencyKeyEntityMapper();

        assertColumns(expected("user_id", "user-1", "idempotency_key", "key-1", "request_hash", "hash-1",
                "activity_id", 201L, "created_at", at(1)),
                new NoteIdempotencyRecord("user-1", "key-1", "hash-1", 201L, at(1)),
                mapper::toEntity, mapper::toDomain);
    }

    @Test
    void accessLog_keepsEachColumn() {
        var mapper = new OwnerLeadAccessLogEntityMapper();

        assertColumns(expected("id", 201L, "lead_id", "lead-1", "user_id", "user-1", "accessed_at", at(1)),
                OwnerLeadAccessLog.load(201L, OwnerLeadId.of("lead-1"), "user-1", at(1)),
                mapper::toEntity, mapper::toDomain);
    }

    @Test
    void intentChange_keepsEachColumn() {
        var mapper = new OwnerLeadIntentChangeEntityMapper();

        assertColumns(expected("id", 201L, "lead_id", "lead-1", "from_intent", OwnerLeadIntent.LONG_TERM_RENT,
                "to_intent", OwnerLeadIntent.SALE, "from_price_amount", BigDecimal.valueOf(12_500_000L),
                "from_price_unit", PriceUnit.MONTH, "to_price_amount", BigDecimal.valueOf(3_000_000_000L),
                "to_price_unit", PriceUnit.TOTAL, "reason", "reason-1",
                "basis_confirmed_on", LocalDate.of(2026, 11, 2), "basis_text", "basis-1", "actor_user_id", "actor-1",
                "new_intent_cycle", 2, "occurred_at", at(1)),
                OwnerLeadIntentChange.load(201L, OwnerLeadId.of("lead-1"), OwnerLeadIntent.LONG_TERM_RENT,
                        price(12_500_000L, OwnerLeadIntent.LONG_TERM_RENT), OwnerLeadIntent.SALE,
                        price(3_000_000_000L, OwnerLeadIntent.SALE), "reason-1",
                        new ConfirmationBasis(LocalDate.of(2026, 11, 2), "basis-1"), "actor-1", 2, at(1)),
                mapper::toEntity, mapper::toDomain);
    }

    @Test
    void territoryChange_keepsEachColumn() {
        var mapper = new SaleTerritoryChangeEntityMapper();

        assertColumns(expected("id", 201L, "ward_code", "20194", "old_user_id", "old-1", "new_user_id", "new-1",
                "actor_user_id", "actor-1", "occurred_at", at(1)),
                SaleTerritoryChange.load(201L, "20194", "old-1", "new-1", "actor-1", at(1)),
                mapper::toEntity, mapper::toDomain);
    }

    /** Read only: an upsert statement writes the row. */
    @Test
    void territory_readsEachColumnIntoItsOwnField() {
        SaleTerritoryEntity row = SaleTerritoryEntity.builder().wardCode("20194").userId("user-1").assignedBy("leader-1")
                .assignedAt(at(1)).build();
        assertEquals(expected("ward_code", "20194", "user_id", "user-1", "assigned_by", "leader-1", "assigned_at", at(1)),
                StoredColumns.of(row));

        SaleTerritory territory = new SaleTerritoryEntityMapper().toDomain(row);

        assertEquals("20194", territory.getWardCode());
        assertEquals("user-1", territory.getUserId());
        assertEquals("leader-1", territory.getAssignedBy());
        assertEquals(at(1), territory.getAssignedAt());
    }

    @Test
    void workNoticeState_keepsEachColumn() {
        var mapper = new WorkNoticeStateEntityMapper();

        assertColumns(expected("id", (short) 1, "covered_until", at(1), "counted_on", LocalDate.of(2026, 11, 2),
                "notices", 3, "unassigned_notices", 4),
                WorkNoticeState.load(at(1), LocalDate.of(2026, 11, 2), 3, 4),
                mapper::toEntity, mapper::toDomain);
    }

    /** What the row holds after the way out, and that reading it and writing it again changes no column. */
    private static <D, E> void assertColumns(Map<String, Object> columns, D stored, Function<D, E> toEntity,
                                             Function<E, D> toDomain) {
        E row = toEntity.apply(stored);

        assertEquals(columns, StoredColumns.of(row));
        assertEquals(columns, StoredColumns.of(toEntity.apply(toDomain.apply(row))));
    }

    private static Optional<AskingPrice> price(long amount, OwnerLeadIntent intent) {
        return Optional.of(AskingPrice.of(amount, AskingPrice.CURRENCY, intent.requiredPriceUnit(), intent));
    }

    private static Instant at(int minute) {
        return Instant.parse("2026-11-01T01:00:00Z").plusSeconds(60L * minute);
    }
}
