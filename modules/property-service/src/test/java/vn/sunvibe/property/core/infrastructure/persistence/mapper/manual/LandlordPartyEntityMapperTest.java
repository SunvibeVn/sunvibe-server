package vn.sunvibe.property.core.infrastructure.persistence.mapper.manual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.party.ContactCheck;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyHistoryEntry;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyHistoryType;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyState;
import vn.sunvibe.property.core.domain.model.party.LeadSender;
import vn.sunvibe.property.core.domain.model.party.WithdrawalChannel;
import vn.sunvibe.property.core.domain.model.party.WithdrawalInformant;
import vn.sunvibe.property.core.domain.model.party.WithdrawalReport;
import vn.sunvibe.property.core.infrastructure.persistence.entity.party.LandlordPartyEntity;
import vn.sunvibe.property.core.infrastructure.persistence.entity.party.LandlordPartyHistoryEntity;

/**
 * A landlord record and its history keep every value in its own field through the row and back: each parameter has a
 * value no other parameter has, so two arguments swapped in the mapper or in {@code load} fail here.
 */
class LandlordPartyEntityMapperTest {

    private static final LandlordPartyId ID = LandlordPartyId.of("party-1");

    private final LandlordPartyEntityMapper mapper = new LandlordPartyEntityMapper();

    @Test
    void load_everyFieldDistinct_survivesTheMapperRoundTrip() {
        LandlordParty back = mapper.toDomain(mapper.toEntity(record()));

        assertEquals(ID, back.getId());
        assertEquals("name-1", back.getFullName());
        assertEquals("phone-1", back.getPhone());
        assertEquals(LandlordPartyState.STOPPED, back.getState());
        assertEquals(2, back.getStops());
        assertEquals(at(1), back.getCheckedAt());
        assertEquals(at(2), back.getRecheckSince());
        assertEquals("pending-name-1", back.getPendingName());
        assertEquals("pending-phone-1", back.getPendingPhone());
        assertEquals("creator-1", back.getCreatedByUserId());
        assertEquals("name-typer-1", back.getNameByUserId());
        assertEquals("phone-typer-1", back.getPhoneByUserId());
        assertEquals("pending-name-typer-1", back.getPendingNameByUserId());
        assertEquals("pending-phone-typer-1", back.getPendingPhoneByUserId());
        assertEquals(at(3), back.getDiscardedAt());
        assertEquals(at(4), back.getForgottenAt());
        assertEquals(7L, back.getVersion());
        assertEquals(at(5), back.getCreatedAt());
        assertEquals(at(6), back.getUpdatedAt());
    }

    @Test
    void entry_everyFieldDistinct_survivesTheMapperRoundTrip() {
        ContactCheck check = new ContactCheck(at(1), CheckMethod.CALL,
                Set.of(CheckNumber.LANDLORD_PHONE, CheckNumber.LEAD_PHONE), LeadSender.OTHER_NOT_STAFF, "questions-1");
        WithdrawalReport withdrawal = new WithdrawalReport(LocalDate.of(2026, 12, 3), WithdrawalChannel.MESSAGE,
                WithdrawalInformant.OTHER_PERSON);
        LandlordPartyHistoryEntry stored = new LandlordPartyHistoryEntry(9L, ID, LandlordPartyHistoryType.ACCEPTED,
                "actor-1", "lead-1", "proof-1", "basis-1", check, withdrawal, at(2));

        LandlordPartyHistoryEntry back = mapper.toDomain(mapper.toEntity(stored));

        assertEquals(9L, back.id());
        assertEquals(ID, back.partyId());
        assertEquals(LandlordPartyHistoryType.ACCEPTED, back.type());
        assertEquals("actor-1", back.actorUserIdOrNull());
        assertEquals("lead-1", back.leadIdOrNull());
        assertEquals("proof-1", back.proofIdOrNull());
        assertEquals("basis-1", back.basisOrNull());
        assertEquals(check, back.checkOrNull());
        assertEquals(withdrawal, back.withdrawalOrNull());
        assertEquals(at(2), back.occurredAt());
    }

    @Test
    void entry_checkedInPerson_storesNoNumbersAsNull() {
        ContactCheck check = new ContactCheck(at(1), CheckMethod.IN_PERSON, Set.of(), LeadSender.LANDLORD,
                "questions-1");

        LandlordPartyHistoryEntity entity = mapper.toEntity(checked(check));

        assertNull(entity.getNumbersUsed());
        assertEquals(Set.of(), mapper.toDomain(entity).checkOrNull().numbersUsed());
    }

    @Test
    void entry_withoutCheckAndWithdrawal_readsThemAsNull() {
        LandlordPartyHistoryEntry back = mapper.toDomain(mapper.toEntity(new LandlordPartyHistoryEntry(9L, ID,
                LandlordPartyHistoryType.CREATED, "actor-1", "lead-1", null, null, null, null, at(2))));

        assertNull(back.checkOrNull());
        assertNull(back.withdrawalOrNull());
        assertNull(back.proofIdOrNull());
        assertNull(back.basisOrNull());
    }

    @Test
    void numbers_areStoredInTheOrderOfTheEnum() {
        LandlordPartyHistoryEntity entity = mapper.toEntity(checked(new ContactCheck(at(1), CheckMethod.CALL,
                Set.of(CheckNumber.ORIGINAL_DOCUMENT_PHONE, CheckNumber.LEAD_PHONE), LeadSender.LANDLORD,
                "questions-1")));

        assertEquals("LEAD_PHONE,ORIGINAL_DOCUMENT_PHONE", entity.getNumbersUsed());
    }

    @Test
    void entities_toString_showIdsOnly() {
        LandlordPartyEntity party = mapper.toEntity(record());
        LandlordPartyHistoryEntity entry = mapper.toEntity(checked(new ContactCheck(at(1), CheckMethod.IN_PERSON,
                Set.of(), LeadSender.LANDLORD, "questions-1")));

        assertEquals("LandlordPartyEntity[party-1]", party.toString());
        assertEquals("LandlordPartyHistoryEntity[9]", entry.toString());
    }

    /** The entities and the builders that fill them, each with a value in every text it holds. */
    @Test
    void builders_printNothingPrivate() {
        var party = LandlordPartyEntity.builder().id("party-1").fullName("name-1").phone("phone-1").pendingName("name-2")
                .pendingPhone("phone-2").createdByUserId("typer-1").nameByUserId("typer-2").phoneByUserId("typer-3")
                .pendingNameByUserId("typer-4").pendingPhoneByUserId("typer-5");
        var entry = LandlordPartyHistoryEntity.builder().id(9L).partyId("party-1").actorUserId("typer-1").leadId("lead-1")
                .proofId("proof-1").basis("basis-1");

        for (Object printed : List.of(party, party.build(), entry, entry.build())) {
            for (String value : List.of("name-", "phone-", "basis-", "typer-", "lead-", "proof-")) {
                assertFalse(printed.toString().contains(value), printed.getClass().getSimpleName() + " prints " + value);
            }
        }
    }

    private static LandlordParty record() {
        return LandlordParty.load(ID, "name-1", "phone-1", LandlordPartyState.STOPPED, 2, at(1), at(2),
                "pending-name-1", "pending-phone-1", "creator-1", "name-typer-1", "phone-typer-1",
                "pending-name-typer-1", "pending-phone-typer-1", at(3), at(4), 7L, at(5), at(6));
    }

    private static LandlordPartyHistoryEntry checked(ContactCheck check) {
        return new LandlordPartyHistoryEntry(9L, ID, LandlordPartyHistoryType.CONTACT_KEPT, "actor-1", "lead-1", null,
                "basis-1", check, null, at(2));
    }

    private static Instant at(int minute) {
        return Instant.parse("2026-12-01T01:00:00Z").plusSeconds(60L * minute);
    }
}
