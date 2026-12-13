package vn.sunvibe.brokerage.core.application.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException;
import vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException;
import vn.sunvibe.brokerage.core.application.query.AgreementDetailView;
import vn.sunvibe.brokerage.core.application.query.OwnerAgreementView;
import vn.sunvibe.brokerage.core.application.query.OwnerAgreementsView;
import vn.sunvibe.brokerage.core.application.query.SurveyTermsView;
import vn.sunvibe.brokerage.core.application.shared.AgreementSwitches;
import vn.sunvibe.brokerage.core.application.shared.external.account.OwnerAccountPort;
import vn.sunvibe.brokerage.core.application.shared.external.lead.BasisLeadFacts;
import vn.sunvibe.brokerage.core.application.shared.external.lead.BasisLeadPort;
import vn.sunvibe.brokerage.core.application.shared.external.property.IntakeOriginFacts;
import vn.sunvibe.brokerage.core.application.shared.external.property.IntakeOriginPort;
import vn.sunvibe.brokerage.core.application.shared.external.property.UnitLocationFacts;
import vn.sunvibe.brokerage.core.application.shared.external.property.UnitLocationPort;
import vn.sunvibe.brokerage.core.application.shared.external.survey.SourceTermsPort;
import vn.sunvibe.brokerage.core.application.usecase.AgreementQueryUseCase;
import vn.sunvibe.brokerage.core.application.usecase.StaffViewer;
import vn.sunvibe.brokerage.core.domain.model.agreement.ActivationStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementAccessType;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementSuspension;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementTermination;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementVersion;
import vn.sunvibe.brokerage.core.domain.model.agreement.BrokerageAgreement;
import vn.sunvibe.brokerage.core.domain.model.agreement.OwnerAnswer;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperActivationStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperOutcomeType;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperRecord;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawal;
import vn.sunvibe.brokerage.core.domain.model.agreement.RecordingStatement;
import vn.sunvibe.brokerage.core.domain.policy.agreement.AgreementStopPolicy;
import vn.sunvibe.brokerage.core.domain.policy.agreement.PhotoConsentWithdrawalPolicy;
import vn.sunvibe.brokerage.core.domain.policy.eligibility.EligibilityPolicy;
import vn.sunvibe.brokerage.core.domain.repository.AgreementDomainRepository;
import vn.sunvibe.brokerage.core.domain.repository.AgreementPhotoConsentWithdrawalDomainRepository;
import vn.sunvibe.brokerage.core.domain.repository.AgreementSuspensionDomainRepository;
import vn.sunvibe.brokerage.core.domain.repository.AgreementTrailDomainRepository;
import vn.sunvibe.shared.time.AppClock;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Use Case Implementation - the reads of a brokerage agreement (E05-S2 spec 3.3, 5.2). The detail is one read-write
 * transaction on purpose: it inserts the access-log row, which a read-only transaction cannot (spec S2-D9). Statements:
 * one agreement read with its versions, one lead read (no lock: a read changes nothing), one insert; for an agreement in
 * effect the reads of the advertising answer (E05-S6 spec S6-D8), and for a manager while a version awaits activation
 * one read of its authors. Everything the view needs is loaded inside the transaction. Both the detail and the owner's
 * read answer the effective state at the wall clock's {@code now} (E05-S5 spec S5-D8, S5-D19; E05-S6 spec S6-D6).
 */
@Service
@RequiredArgsConstructor
public class AgreementQueryService implements AgreementQueryUseCase {

    /**
     * An agreement id is a ULID: 26 characters of upper-case Crockford base 32 digits and letters. The commands check
     * it too, so a malformed id answers as an unknown one everywhere.
     */
    static final Pattern AGREEMENT_ID = Pattern.compile("^[0-9A-Z]{26}$");

    /** E05-S5 spec S5-D1: the owner's read answers at most this many agreements and says when there are more. */
    static final int OWNER_PAGE = 50;

    /**
     * E05-S8 spec S8-D11: the detail answers at most this many suspension records, the newest first, and says when there
     * are more; an agreement lasts at most 12 months (brokerage-agreement BR-6).
     */
    static final int DETAIL_SUSPENSIONS = 20;

    /**
     * E05-S9a spec S9a-D8: the detail answers at most this many photo permission withdrawal records, the newest first,
     * and says when there are more; the bound of the suspensions' list.
     */
    static final int DETAIL_PHOTO_CONSENT_WITHDRAWALS = 20;

    /**
     * brokerage-agreement BR-16: the roles that may decide an activation (SUPER_ADMIN through the hierarchy); the
     * managers of the stop rule too (E05-S8 plan E05S8-P4).
     */
    static final Set<String> DECIDER_ROLES = Set.of("ROLE_SALE_LEADER", "ROLE_SALES_MANAGER", "ROLE_ADMIN");

    private final AgreementDomainRepository agreements;
    private final BasisLeadPort leads;
    private final AgreementTrailDomainRepository trail;
    private final IntakeOriginPort origins;
    private final SourceTermsPort sourceTerms;
    private final OwnerAccountPort accounts;
    private final UnitLocationPort locations;
    private final AdvertisingRightAssembler assembler;
    /** The suspension records the detail answers (E05-S8 spec S8-D11). */
    private final AgreementSuspensionDomainRepository suspensions;
    /** Whether the landlord's online answers are on (E05-S11 spec S11-D16). */
    private final AgreementSwitches switches;
    /** The photo permission withdrawal records the detail answers (E05-S9a spec S9a-D8). */
    private final AgreementPhotoConsentWithdrawalDomainRepository withdrawals;

    @Override
    @Transactional
    public AgreementDetailView detail(String agreementId, StaffViewer viewer) {
        BrokerageAgreement stored = find(agreementId);
        // brokerage-agreement BR-16: staff who may see the agreement's basis lead read it; any other caller gets the
        // answer of an unknown id, and a refused read opens nothing, so it is not logged.
        BasisLeadFacts lead = visibleLead(stored, viewer);
        Instant now = AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
        // brokerage-agreement BR-17: opening the detail of an agreement is logged; no detail without its row. The row
        // covers the advertising answer too, which holds the private terms (E05-S6 spec S6-D8).
        trail.recordAccess(viewer.userId(), stored.getId(), AgreementAccessType.DETAIL_READ, now);
        // brokerage-agreement BR-10, BR-11, BR-5 (E05-S5 spec S5-D8, E05-S6 spec S6-D6): a version past its 7 or 14 days
        // reads LAPSED from its deadline on, and an activated version EFFECTIVE from its start, whether or not the jobs
        // have stored it yet; the data version stays the stored row's, so the next command matches it.
        BrokerageAgreement agreement = stored.effectiveAt(now);
        AgreementVersion awaiting = awaitingActivationOrNull(agreement, now);
        boolean assignedSale = EligibilityPolicy.assignedSale(lead.assignedUserIdOrNull(), viewer.userId(),
                viewer.expandedAuthorities());
        // E05-S8 spec S8-D11: the newest records, one more read to tell whether older ones exist (a bounded read)
        List<AgreementSuspension> records = suspensions.newestOf(agreement.getId(), DETAIL_SUSPENSIONS + 1);
        // E05-S9a spec S9a-D8: the same bounded read of the photo permission withdrawals
        List<PhotoConsentWithdrawal> withdrawn = withdrawals.newestOf(agreement.getId(),
                DETAIL_PHOTO_CONSENT_WITHDRAWALS + 1);
        boolean manager = viewer.expandedAuthorities().stream().anyMatch(DECIDER_ROLES::contains);
        return new AgreementDetailView(agreement.getId(), agreement.getStatus(), agreement.getTransactionType(),
                agreement.getUnitId(), agreement.getUnitCodeOrNull(), agreement.getBasisLeadId(),
                agreement.getCreatedAt(), agreement.getVersions().stream()
                .map(version -> versionView(version, true)).toList(),
                stored.getRowVersionOrNull(),
                assignedSale,
                assembler.answers(List.of(agreement), now).getFirst(),
                mayDecideActivation(agreement, awaiting, lead, viewer),
                activationStatementOrNull(awaiting),
                agreement.getEndedAtOrNull(),
                terminationView(agreement.getTerminationOrNull()),
                records.stream().limit(DETAIL_SUSPENSIONS).map(AgreementQueryService::suspensionView).toList(),
                records.size() > DETAIL_SUSPENSIONS,
                // brokerage-agreement BR-14 to BR-16 (E05-S8 spec S8-D11): a hint from the rule the commands use
                AgreementStopPolicy.allowedActions(agreement.getStatus(), assignedSale,
                        viewer.userId().equals(lead.assignedUserIdOrNull()), manager),
                paperRecordStatementOrNull(agreement, now),
                withdrawn.stream().limit(DETAIL_PHOTO_CONSENT_WITHDRAWALS)
                        .map(AgreementQueryService::photoConsentWithdrawalView).toList(),
                withdrawn.size() > DETAIL_PHOTO_CONSENT_WITHDRAWALS,
                // brokerage-agreement BR-16 (E05-S9a spec S9a-D5): a hint from the rule the command uses
                PhotoConsentWithdrawalPolicy.mayRecord(assignedSale, manager)
                        && PhotoConsentWithdrawalPolicy.admits(agreement.getStatus()));
    }

    /** One withdrawal record without its recorder's id (E05-S9a spec S9a-D8). */
    private static AgreementDetailView.PhotoConsentWithdrawalView photoConsentWithdrawalView(
            PhotoConsentWithdrawal record) {
        return new AgreementDetailView.PhotoConsentWithdrawalView(record.type(), record.reportedOn(), record.channel(),
                record.source(), record.recordedAt());
    }

    /**
     * E05-S11 spec S11-D6, plan S11-P2: the statement of the awaiting version's basis. The paper one on a SIGNED record;
     * the old one on the owner's online confirmation where the landlord's online answers are on; none where they are
     * off, since nothing can activate that version then (E-19).
     */
    private AgreementDetailView.ActivationStatementView activationStatementOrNull(AgreementVersion awaitingOrNull) {
        if (awaitingOrNull == null) {
            return null;
        }
        int versionNo = awaitingOrNull.getVersionNo();
        if (signedPaper(awaitingOrNull)) {
            return new AgreementDetailView.ActivationStatementView(PaperActivationStatement.VERSION,
                    PaperActivationStatement.text(versionNo));
        }
        if (!switches.ownerOnlineAnswersEnabled()) {
            return null;
        }
        return new AgreementDetailView.ActivationStatementView(ActivationStatement.VERSION,
                ActivationStatement.text(versionNo));
    }

    private static boolean signedPaper(AgreementVersion version) {
        PaperRecord record = version.getPaperRecordOrNull();
        return record != null && record.outcome() == PaperOutcomeType.SIGNED;
    }

    /**
     * E05-S11 spec S11-D12: the statement that records the signed paper of the latest version while that version waits
     * for its owner within its 7 days, for every reader (the text is not private; the commands decide who records).
     */
    private static AgreementDetailView.PaperRecordStatementView paperRecordStatementOrNull(BrokerageAgreement agreement,
                                                                                           Instant now) {
        AgreementVersion latest = agreement.getVersions().getLast();
        if (!latest.answerableAt(now)) {
            return null;
        }
        return new AgreementDetailView.PaperRecordStatementView(RecordingStatement.VERSION,
                RecordingStatement.text(latest.getVersionNo(), agreement.getUnitCodeOrNull()));
    }

    private static AgreementDetailView.TerminationView terminationView(AgreementTermination terminationOrNull) {
        if (terminationOrNull == null) {
            return null;
        }
        return new AgreementDetailView.TerminationView(terminationOrNull.type(), terminationOrNull.reportedOnOrNull(),
                terminationOrNull.channelOrNull(), terminationOrNull.introducedOrNull(), terminationOrNull.noteOrNull(),
                terminationOrNull.terminatedAt());
    }

    /** One record without its users' ids (E05-S8 spec S8-D11). */
    private static AgreementDetailView.SuspensionView suspensionView(AgreementSuspension record) {
        return new AgreementDetailView.SuspensionView(record.reasonType(), record.noteOrNull(), record.suspendedAt(),
                record.releasedAtOrNull(), record.releaseReasonOrNull());
    }

    /** The confirmed version a manager may activate or refuse at {@code now}; null when none awaits activation. */
    private static AgreementVersion awaitingActivationOrNull(BrokerageAgreement agreement, Instant now) {
        if (agreement.getStatus() != AgreementStatus.AWAITING_CONFIRMATION) {
            return null;
        }
        return agreement.getVersions().stream().filter(version -> version.activatableAt(now)).findFirst()
                .orElse(null);
    }

    /**
     * The hint of E05-S6 spec S6-D8 (plan E05S6-P6): a viewer holding SALE_LEADER, SALES_MANAGER or ADMIN, while a
     * version awaits activation, who is not the basis lead's current assignee, did not record that version's paper
     * (E05-S11 spec S11-D6) and wrote no version from 1 to n (brokerage-agreement BR-11, BR-16; spec S6-D2). Any other
     * viewer is answered false with no read of the authors.
     */
    private boolean mayDecideActivation(BrokerageAgreement agreement, AgreementVersion awaitingOrNull,
                                        BasisLeadFacts lead, StaffViewer viewer) {
        if (awaitingOrNull == null || viewer.expandedAuthorities().stream().noneMatch(DECIDER_ROLES::contains)
                || viewer.userId().equals(lead.assignedUserIdOrNull())) {
            return false;
        }
        PaperRecord record = awaitingOrNull.getPaperRecordOrNull();
        if (record != null && viewer.userId().equals(record.recordedByUserId())) {
            return false;
        }
        return !trail.versionAuthors(agreement.getId(), awaitingOrNull.getVersionNo()).contains(viewer.userId());
    }

    /**
     * One read-write transaction (E05-S5 plan E05S5-P5: it writes the access rows). Statements when the caller is an
     * eligible owner: auth's standing, the ids of at most 51 agreements and the three fetches of their versions, fee rows
     * and tier rows, one location read for the units of the 50 answered, one batch of access rows. When not: auth's
     * standing only. Where the landlord's online answers are off: nothing (E05-S11 spec S11-D16).
     */
    @Override
    @Transactional
    public OwnerAgreementsView ownerAgreements(String ownerUserId) {
        // brokerage-agreement US-2 AC-1 (E05-S11 spec S11-D16 item 6): where the landlord's online answers are off, the
        // list is not found for anyone, before any read.
        if (!switches.ownerOnlineAnswersEnabled()) {
            throw new BrokerageNotFoundException();
        }
        // brokerage-agreement US-2 AC-1: a staff account, a locked account or another non-owner gets the same answer as
        // an owner with nothing, and nothing of an agreement is read for it.
        if (!accounts.eligibleOwner(ownerUserId)) {
            return new OwnerAgreementsView(List.of(), false);
        }
        Instant now = AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
        List<BrokerageAgreement> found = agreements.sentToOwner(ownerUserId, OWNER_PAGE + 1);
        List<BrokerageAgreement> page = found.size() > OWNER_PAGE ? found.subList(0, OWNER_PAGE) : found;
        if (page.isEmpty()) {
            return new OwnerAgreementsView(List.of(), false);
        }
        Map<String, UnitLocationFacts> located = new HashMap<>();
        locations.locate(page.stream().map(BrokerageAgreement::getUnitId).distinct().toList())
                .forEach(facts -> located.put(facts.unitId(), facts));
        List<OwnerAgreementView> items = page.stream()
                .map(agreement -> ownerView(agreement.effectiveAt(now), located.get(agreement.getUnitId()), now))
                .toList();
        // brokerage-agreement BR-17: the owner's opening of each agreement's detail is logged.
        trail.recordAccesses(ownerUserId, page.stream().map(BrokerageAgreement::getId).toList(),
                AgreementAccessType.OWNER_DETAIL_READ, now);
        return new OwnerAgreementsView(items, found.size() > OWNER_PAGE);
    }

    /**
     * The owner's view of one agreement in its effective state: only what was sent to them (brokerage-agreement BR-5: a
     * draft is never shown), and the statement of the version they may answer now (BR-10; E05-S5 spec S5-D3).
     */
    private static OwnerAgreementView ownerView(BrokerageAgreement agreement, UnitLocationFacts locationOrNull,
                                                Instant now) {
        OwnerAgreementsView.StatementView statement = agreement.getVersions().stream()
                .filter(version -> version.answerableAt(now))
                .findFirst()
                .map(version -> new OwnerAgreementsView.StatementView(AgreementStatement.VERSION,
                        AgreementStatement.text(version.getVersionNo(), agreement.getUnitCodeOrNull())))
                .orElse(null);
        return new OwnerAgreementView(agreement.getId(), agreement.getStatus(), agreement.getTransactionType(),
                agreement.getUnitCodeOrNull(),
                locationOrNull == null ? null : locationOrNull.locationLabelOrNull(),
                locationOrNull == null ? null : locationOrNull.streetOrNull(),
                locationOrNull == null ? null : locationOrNull.wardNameOrNull(),
                agreement.getVersions().stream().filter(version -> version.getSentAtOrNull() != null)
                        .map(version -> versionView(version, false)).toList(),
                statement);
    }

    /**
     * One version as staff or its owner reads it. The activation decision and the paper record are staff data
     * (brokerage-agreement BR-17: the document values, Sunvibe's signatory, the refusal note and the staff's reason):
     * the owner's read leaves them out (E05-S6 spec S6-D21, E05-S11 spec S11-D12), and answers its activateBy only.
     */
    private static AgreementDetailView.VersionView versionView(AgreementVersion version, boolean staff) {
        OwnerAnswer answer = version.getOwnerAnswerOrNull();
        return new AgreementDetailView.VersionView(version.getVersionNo(), version.getStatus(),
                version.getPeriod().startDate(), version.getPeriod().endDate(), version.getCreatedAt(),
                version.getAdvertisingScope(), version.getPhotoConsent(), version.getTerms(), version.getFee(),
                version.getSentAtOrNull(), version.answerByOrNull(), answer == null ? null : answer.answeredAt(),
                answer == null ? null : answer.rejectionReasonOrNull(), version.activateByOrNull(),
                staff ? version.getActivationOrNull() : null, staff ? version.getPaperRecordOrNull() : null);
    }

    /**
     * One read-only transaction (survey's published read needs one): the agreement, the basis lead's visibility (no
     * lock), the origin of the draft's basis intake, then the current survey source of that lead and cycle, used only
     * when it is still the revision the intake rests on (E05-S3 spec S3-D11). It writes nothing: it opens no agreement
     * detail, so no access log (brokerage-agreement BR-17).
     */
    @Override
    @Transactional(readOnly = true)
    public SurveyTermsView surveyTerms(String agreementId, StaffViewer viewer) {
        BrokerageAgreement agreement = find(agreementId);
        visibleLead(agreement, viewer);
        AgreementVersion draft = agreement.draft().orElseThrow(AgreementRefusedException::notDraft);
        IntakeOriginFacts origin = origins.originOf(draft.getBasisIntakeId()).orElse(null);
        // The viewer-less survey read reaches only the lead whose visibility was checked above.
        if (origin == null || !origin.leadId().equals(draft.getBasisLeadId())) {
            return SurveyTermsView.EMPTY;
        }
        String spaceId = origin.spaceIdByUnitId().get(agreement.getUnitId());
        if (spaceId == null) {
            return SurveyTermsView.EMPTY;
        }
        // brokerage-agreement BR-2: a revision marked or replaced since the intake no longer stands as its source.
        return sourceTerms.currentTerms(origin.leadId(), origin.intentCycle())
                .filter(source -> source.revisionId().equals(origin.sourceRevisionId()))
                .map(source -> TermsProposalAssembler.proposal(source, spaceId))
                .orElse(SurveyTermsView.EMPTY);
    }

    /** The agreement of a well-formed id; a malformed or unknown one answers as not found, before any other read. */
    private BrokerageAgreement find(String agreementId) {
        if (agreementId == null || !AGREEMENT_ID.matcher(agreementId).matches()) {
            throw new BrokerageNotFoundException();
        }
        return agreements.findById(agreementId).orElseThrow(BrokerageNotFoundException::new);
    }

    private BasisLeadFacts visibleLead(BrokerageAgreement agreement, StaffViewer viewer) {
        return leads.findVisible(agreement.getBasisLeadId(), viewer.userId(), viewer.expandedAuthorities())
                .orElseThrow(BrokerageNotFoundException::new);
    }
}
