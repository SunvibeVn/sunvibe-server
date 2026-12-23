package vn.sunvibe.property.core.infrastructure.persistence.mapper.manual;

import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.party.ContactCheck;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyHistoryEntry;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.WithdrawalReport;
import vn.sunvibe.property.core.infrastructure.persistence.entity.party.LandlordPartyEntity;
import vn.sunvibe.property.core.infrastructure.persistence.entity.party.LandlordPartyHistoryEntity;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/** Maps landlord records and their history both ways, every column of each. */
@Component
public class LandlordPartyEntityMapper {

    private static final String SEPARATOR = ",";

    public LandlordParty toDomain(LandlordPartyEntity entity) {
        return LandlordParty.load(LandlordPartyId.of(entity.getId()), entity.getFullName(), entity.getPhone(),
                entity.getState(), entity.getStops(), entity.getCheckedAt(), entity.getRecheckSince(),
                entity.getPendingName(), entity.getPendingPhone(), entity.getCreatedByUserId(),
                entity.getNameByUserId(), entity.getPhoneByUserId(), entity.getPendingNameByUserId(),
                entity.getPendingPhoneByUserId(), entity.getDiscardedAt(), entity.getForgottenAt(), entity.getVersion(),
                entity.getCreatedAt(), entity.getUpdatedAt());
    }

    public LandlordPartyEntity toEntity(LandlordParty domain) {
        return LandlordPartyEntity.builder()
                .id(domain.getId().getValue())
                .fullName(domain.getFullName())
                .phone(domain.getPhone())
                .state(domain.getState())
                .stops(domain.getStops())
                .checkedAt(domain.getCheckedAt())
                .recheckSince(domain.getRecheckSince())
                .pendingName(domain.getPendingName())
                .pendingPhone(domain.getPendingPhone())
                .createdByUserId(domain.getCreatedByUserId())
                .nameByUserId(domain.getNameByUserId())
                .phoneByUserId(domain.getPhoneByUserId())
                .pendingNameByUserId(domain.getPendingNameByUserId())
                .pendingPhoneByUserId(domain.getPendingPhoneByUserId())
                .discardedAt(domain.getDiscardedAt())
                .forgottenAt(domain.getForgottenAt())
                .version(domain.getVersion())
                .createdAt(domain.getCreatedAt())
                .updatedAt(domain.getUpdatedAt())
                .build();
    }

    public LandlordPartyHistoryEntry toDomain(LandlordPartyHistoryEntity entity) {
        ContactCheck check = entity.getCheckMethod() == null ? null : new ContactCheck(entity.getContactedAt(),
                entity.getCheckMethod(), numbers(entity.getNumbersUsed()), entity.getLeadSentBy(),
                entity.getQuestionVersion());
        WithdrawalReport withdrawal = entity.getToldOn() == null ? null
                : new WithdrawalReport(entity.getToldOn(), entity.getChannel(), entity.getInformant());
        return new LandlordPartyHistoryEntry(entity.getId(), LandlordPartyId.of(entity.getPartyId()), entity.getType(),
                entity.getActorUserId(), entity.getLeadId(), entity.getProofId(), entity.getBasis(), check, withdrawal,
                entity.getOccurredAt());
    }

    public LandlordPartyHistoryEntity toEntity(LandlordPartyHistoryEntry domain) {
        ContactCheck check = domain.checkOrNull();
        WithdrawalReport withdrawal = domain.withdrawalOrNull();
        return LandlordPartyHistoryEntity.builder()
                .id(domain.id())
                .partyId(domain.partyId().getValue())
                .type(domain.type())
                .actorUserId(domain.actorUserIdOrNull())
                .leadId(domain.leadIdOrNull())
                .proofId(domain.proofIdOrNull())
                .basis(domain.basisOrNull())
                .contactedAt(check == null ? null : check.contactedAt())
                .checkMethod(check == null ? null : check.method())
                .numbersUsed(check == null ? null : numbers(check.numbersUsed()))
                .leadSentBy(check == null ? null : check.leadSentBy())
                .questionVersion(check == null ? null : check.questionVersion())
                .toldOn(withdrawal == null ? null : withdrawal.toldOn())
                .channel(withdrawal == null ? null : withdrawal.channel())
                .informant(withdrawal == null ? null : withdrawal.informant())
                .occurredAt(domain.occurredAt())
                .build();
    }

    /** No number is null, never an empty text; the set keeps the order of the enum, so equal sets are equal texts. */
    private static String numbers(Set<CheckNumber> numbers) {
        return numbers.isEmpty() ? null
                : numbers.stream().map(CheckNumber::name).collect(Collectors.joining(SEPARATOR));
    }

    private static Set<CheckNumber> numbers(String stored) {
        return stored == null ? Set.of()
                : Arrays.stream(stored.split(SEPARATOR)).map(CheckNumber::valueOf).collect(Collectors.toSet());
    }
}
