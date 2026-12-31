package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.service.intake.AccountConfirmationChecks.OfLead;
import vn.sunvibe.property.core.application.shared.external.user.StaffDirectoryPort;
import vn.sunvibe.property.core.application.usecase.intake.LandlordWithdrawalsView.Entries;
import vn.sunvibe.property.core.application.usecase.intake.LandlordWithdrawalsView.Entry;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContext.AccountAnswer;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationAnswer;
import vn.sunvibe.property.core.domain.model.intake.OwnerWithdrawal;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyHistoryEntry;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyHistoryType;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.WithdrawalReport;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerWithdrawalDomainRepository;
import vn.sunvibe.property.core.domain.repository.PropertyOwnershipDomainRepository;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * What staff recorded of a landlord's withdrawals and stops, and of what a landlord said about old confirmations, as managers and
 * checkers read it (property-create paper-owner spec 7.1, 7.2). No entry names a landlord, an account or a lead.
 */
@Component
@RequiredArgsConstructor
class LandlordStopAssembler {

    private static final int NEWEST = 50;

    private final OwnerWithdrawalDomainRepository withdrawals;
    private final LandlordPartyDomainRepository parties;
    private final PropertyOwnershipDomainRepository ownerships;
    private final StaffDirectoryPort staff;

    /** The withdrawals recorded on this lead. */
    Entries withdrawals(String leadId) {
        List<OwnerWithdrawal> newest = withdrawals.findNewestByLead(leadId, NEWEST);
        return entries(withdrawals.countByLead(leadId), newest.stream()
                .map(row -> new Recorded(row.report(), row.recordedAt(), row.recordedByUserId())).toList());
    }

    /** The stops of everything this landlord has, on whatever lead they were recorded. */
    Entries stops(LandlordPartyId partyId) {
        List<LandlordPartyHistoryEntry> newest = parties.newestOfType(partyId, LandlordPartyHistoryType.STOPPED, NEWEST);
        return entries(parties.countOfType(partyId, LandlordPartyHistoryType.STOPPED), newest.stream()
                .map(row -> new Recorded(row.withdrawalOrNull(), row.occurredAt(), row.actorUserIdOrNull())).toList());
    }

    /** What the landlord said about the accounts that once confirmed the lead, the latest first. */
    List<AccountAnswer> answers(OfLead ofLead) {
        List<OldConfirmationAnswer> newest = ofLead.answers().reversed().stream().limit(NEWEST).toList();
        Map<String, String> names = staff.displayNames(newest.stream().map(OldConfirmationAnswer::recordedByUserId).distinct().toList());
        return newest.stream().map(row -> new AccountAnswer(row.recordedAt(), names.get(row.recordedByUserId()), row.answer(),
                row.confirmedBy(), row.contactedAtOrNull(), row.methodOrNull(), row.numbersUsed(), row.leadSentBy(), row.basis(),
                ofLead.holds(row))).toList();
    }

    /** How many homes of the landlord a command about the record concerns. */
    int affectedProperties(LandlordPartyId partyId, Instant now) {
        return Math.toIntExact(ownerships.countHomesOf(partyId, IntakeCommandSupport.today(now)));
    }

    private Entries entries(long total, List<Recorded> newest) {
        Map<String, String> names = staff.displayNames(newest.stream().map(Recorded::byUserId).distinct().toList());
        return new Entries(total, newest.stream().map(row -> new Entry(row.report().toldOn(), row.report().channel(),
                row.report().informant(), row.at(), names.get(row.byUserId()))).toList());
    }

    private record Recorded(WithdrawalReport report, Instant at, String byUserId) {
    }
}
