package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeHistoryEntry;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.shared.external.snapshot.OwnerSnapshotCodec;
import vn.sunvibe.property.core.application.shared.external.user.OwnerNotice;
import vn.sunvibe.property.core.application.shared.external.user.OwnerStandingFacts;
import vn.sunvibe.property.core.application.shared.external.user.PasswordCheck;
import vn.sunvibe.property.core.application.shared.external.user.UserDirectoryPort;
import vn.sunvibe.property.core.application.usecase.intake.OwnerConfirmationDetails;
import vn.sunvibe.property.core.application.usecase.intake.OwnerConfirmationItem;
import vn.sunvibe.property.core.application.usecase.intake.OwnerConfirmationUseCase;
import vn.sunvibe.property.core.application.usecase.intake.OwnerRequestSnapshot;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.OwnerRequest;
import vn.sunvibe.property.core.domain.model.intake.OwnerStatement;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.policy.intake.CurrentRowPolicy;
import vn.sunvibe.property.core.domain.policy.intake.IntakeCodes;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerRequestDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Use Case Implementation - the owner's verbs (property-create intake spec 4.6, 5.4, 7.3). There is no surrounding transaction on
 * purpose: a wrong code and a wrong password must commit their counters though the command is refused, and bcrypt must run with
 * no row locked. The accepted part then runs in one short transaction: lead FOR SHARE, intake, request, then every re-check.
 */
@Service
@RequiredArgsConstructor
public class OwnerConfirmationService implements OwnerConfirmationUseCase {

    private static final String PASSWORD_FIELD = "currentPassword";
    private static final String OWNER_CONFIRMED_EVENT = "OWNER_CONFIRMED";
    /** The event of an account that withdrew its own confirmation. */
    static final String OWNER_WITHDRAWN_EVENT = "OWNER_WITHDRAWN";

    private final OwnerRequestDomainRepository requests;
    private final OwnerProofDomainRepository proofs;
    private final InventoryIntakeDomainRepository intakes;
    private final IntakeTrailDomainRepository trail;
    private final IntakeLeadPort leads;
    private final UserDirectoryPort users;
    private final IntakeEvaluator evaluator;
    private final LiveProofs liveProofs;
    private final IntakeCommandSupport support;
    private final OwnerSnapshotCodec snapshots;
    private final IdGenerator<String> ulidGenerator;
    /** Of the two reads; what changes something runs in a transaction of {@link #commands}. */
    private final TransactionTemplate transaction;
    private final CommandTransaction commands;
    private final LockWaitPort lockWaits;

    @Override
    public List<OwnerConfirmationItem> list(String userId) {
        return transaction.execute(status -> items(userId, IntakeCommandSupport.now()));
    }

    private List<OwnerConfirmationItem> items(String userId, Instant now) {
        if (!users.ownerStanding(userId).eligible()) {
            return List.of();
        }
        List<OwnerRequest> ofAccount = requests.findByTargetUser(userId);
        Map<String, OwnerProof> live = liveProofsOf(ofAccount.stream()
                .filter(request -> !request.isOpen(now) && isConfirmed(request)).toList());
        List<OwnerConfirmationItem> items = new ArrayList<>();
        for (OwnerRequest request : ofAccount) {
            if (request.isOpen(now)) {
                items.add(OwnerConfirmationItem.pending(request.getId(), request.getExpiresAt()));
            } else if (live.containsKey(request.getId())) {
                items.add(OwnerConfirmationItem.confirmed(request.getId(), request.getExpiresAt(),
                        snapshots.read(request.getDisplaySnapshot()), live.get(request.getId()).phraseOpen(now)));
            }
        }
        return items;
    }

    private static boolean isConfirmed(OwnerRequest request) {
        return request.getConsumedAt() != null && request.getDisplaySnapshot() != null;
    }

    /** {@link #liveProof} of each of these requests, by request id; one without a live proof is absent. */
    private Map<String, OwnerProof> liveProofsOf(List<OwnerRequest> confirmed) {
        if (confirmed.isEmpty()) {
            return Map.of();
        }
        Map<String, String> leadByIntake = intakes.findByIds(confirmed.stream().map(OwnerRequest::getIntakeId).distinct()
                .toList()).stream().collect(Collectors.toMap(InventoryIntake::getId, InventoryIntake::getLeadId));
        Map<String, LiveProofs.OfLead> leadsNow = liveProofs.ofLeads(Set.copyOf(leadByIntake.values()));
        Map<String, OwnerProof> live = new HashMap<>();
        for (OwnerRequest request : confirmed) {
            LiveProofs.OfLead ofLead = leadsNow.get(leadByIntake.get(request.getIntakeId()));
            OwnerProof proof = ofLead.liveProofOrNull();
            if (proof != null && !proof.isPaper() && proof.getIntakeId().equals(request.getIntakeId())
                    && request.getId().equals(proof.getRequestId())) {
                live.put(request.getId(), proof);
            }
        }
        return live;
    }

    /** property-create intake spec 4.6 step 3: no lock, because it changes nothing and confirm checks again under the lock. */
    @Override
    public OwnerConfirmationDetails details(String userId, String requestId, String code) {
        OwnerRequest request = bound(userId, requestId);
        requireCode(request, code);
        return transaction.execute(status -> {
            requireUsable(request, stateOf(request, IntakeCommandSupport.now()));
            return details(snapshots.read(request.getDisplaySnapshot()));
        });
    }

    private static OwnerConfirmationDetails details(OwnerRequestSnapshot snapshot) {
        return new OwnerConfirmationDetails(snapshot.leadCode(), snapshot.wardName(), snapshot.assetType(), snapshot.address(),
                snapshot.parts(), new OwnerConfirmationDetails.Statement(OwnerStatement.VERSION, OwnerStatement.TEXT));
    }

    @Override
    public void confirm(String userId, String requestId, String code, String password, String statementVersion) {
        OwnerRequest bound = bound(userId, requestId);
        if (!OwnerStatement.VERSION.equals(statementVersion)) {
            throw invalid();
        }
        requireCode(bound, code);
        requirePassword(userId, password);
        run("confirmation", () -> confirmLocked(userId, bound));
    }

    private void confirmLocked(String userId, OwnerRequest bound) {
        Locked locked = lock(bound);
        Instant now = IntakeCommandSupport.now();
        OwnerRequest request = locked.request();
        InventoryIntake row = locked.row();
        OwnerStandingFacts standing = users.ownerStanding(userId);
        if (!request.isOpen(now) || !standing.eligible()) {
            throw invalid();
        }
        requireUsable(request, evaluator.read(locked.lead(), now));

        // I-3: an earlier row counts, live or not, or the partial unique index would fail the insert
        proofs.findInForce(row.getId()).ifPresent(earlier -> support.voidProof(earlier, now));
        ProofBinding binding = new ProofBinding(row.getLeadId(), row.getIntentCycle(), row.getSourceChecklistId(),
                row.scopeHash());
        proofs.save(OwnerProof.create(ulidGenerator.generateId(), row.getId(), request.getId(), binding, userId,
                OwnerStatement.VERSION, standing.signInLosses(), now));
        request.consume(now);
        requests.save(request);
        row.confirmOwner(now);
        intakes.update(row);
        users.notifyOwner(userId, OwnerNotice.OWNER_CONFIRMED);
        trail.recordEvent(row.getId(), null, OWNER_CONFIRMED_EVENT, now);
    }

    /** property-create intake spec 4.6 step 3: it only voids, so it needs no check of the source or the creator, and it raises no version (A-13). */
    @Override
    public void decline(String userId, String requestId, String code) {
        OwnerRequest bound = bound(userId, requestId);
        requireCode(bound, code);
        run("declined confirmation", () -> {
            Instant now = IntakeCommandSupport.now();
            OwnerRequest request = lock(bound).request();
            if (!request.isOpen(now)) {
                throw invalid();
            }
            request.decline(now);
            requests.save(request);
        });
    }

    @Override
    public void withdraw(String userId, String requestId, String password) {
        OwnerRequest bound = bound(userId, requestId);
        // A proof withdrawn or voided answers before the password counter can move, unless the lead went to paper; one that died
        // another way answers under the lock, which reads the lead for the first time
        if (proofs.findByRequestId(requestId).filter(proof -> proof.inForce() || wentToPaper(proof)).isEmpty()) {
            throw notFound();
        }
        requirePassword(userId, password);
        run("withdrawn confirmation", () -> withdrawLocked(userId, bound));
    }

    private void withdrawLocked(String userId, OwnerRequest bound) {
        Locked locked = lock(bound);
        Instant now = IntakeCommandSupport.now();
        OwnerProof live = liveProof(evaluator.read(locked.lead(), now), locked.request()).orElse(null);
        if (live == null) {
            withdrawAfterPaper(userId, locked);
            return;
        }
        endConfirmation(userId, locked, lockProof(live.getId()).orElseThrow(OwnerConfirmationService::notFound), now);
    }

    private void endConfirmation(String userId, Locked locked, OwnerProof proof, Instant now) {
        OwnerRequest request = locked.request();
        InventoryIntake row = locked.row();
        proof.withdraw(now);
        proofs.save(proof);
        request.clearSnapshot();
        requests.save(request);
        if (row.getStatus().isOpen()) {
            support.closeUndecidedCases(row.getId());
        }
        if (row.getStatus().isOpen() && row.getStatus() != IntakeStatus.DRAFT) {
            row.backToDraft(now);
        } else {
            row.recordChange(now);
            if (proof.getId().equals(row.getProofId())) {
                // property-create intake spec 4.12: a null actor, so no owner name appears, and only for the proof in force of the result
                leads.recordActivity(row.getLeadId(), new IntakeHistoryEntry(IntakeHistoryEntry.Type.INVENTORY_INTAKE_SUSPENDED,
                        null, row.getId(), row.getIntakeNo(), now));
            }
        }
        intakes.update(row);
        users.notifyOwner(userId, OwnerNotice.OWNER_WITHDRAWN);
        trail.recordEvent(row.getId(), null, OWNER_WITHDRAWN_EVENT, now);
    }

    /**
     * The confirmation is over, and the account's word still counts: it is this lead's last stop, so a call from before it
     * carries nothing (property-create paper-owner spec 4.7, PL-43). Each time moves it, the first one sends the mail. No row,
     * case or evidence changes; the assignee gets the form for new evidence and no word about the account. A confirmation that
     * nobody ended, though nothing could use it any more, ends as any other.
     */
    private void withdrawAfterPaper(String userId, Locked locked) {
        OwnerProof proof = proofs.findByRequestId(locked.request().getId()).flatMap(found -> lockProof(found.getId()))
                .filter(this::wentToPaper).orElseThrow(OwnerConfirmationService::notFound);
        Instant now = IntakeCommandSupport.now();
        if (proof.inForce()) {
            endConfirmation(userId, locked, proof, now);
            return;
        }
        boolean first = proof.getWithdrawnAt() == null;
        proof.withdraw(now);
        proofs.save(proof);
        if (first) {
            users.notifyOwner(userId, OwnerNotice.OWNER_WITHDRAWN);
        }
        trail.recordEvent(locked.row().getId(), null, OWNER_WITHDRAWN_EVENT, now);
    }

    /** The lead has evidence on paper, on whatever row, and no manager refused this account's confirmation as a stranger's. */
    private boolean wentToPaper(OwnerProof proof) {
        return proof.getOwnerCheck() != OwnerCheckState.REFUSED && proofs.anyPaperOnLead(proof.getBinding().leadId());
    }

    /**
     * property-create intake spec 5.4: the phrase counter commits by itself; the right phrase then runs under the locks, where the proof must still be
     * live on the current row. The creator need not be the assignee: a proof survives a reassignment (property-create BR-15).
     */
    @Override
    public void enterPhrase(String userId, String requestId, String phrase) {
        OwnerRequest bound = bound(userId, requestId);
        OwnerProof scalar = proofs.findByRequestId(requestId).filter(OwnerProof::inForce)
                .filter(proof -> proof.phraseOpen(IntakeCommandSupport.now())).orElseThrow(OwnerConfirmationService::invalid);
        if (!IntakeCodes.matches(scalar.getId(), phrase, scalar.getPhraseHash())) {
            run("wrong phrase", () -> proofs.countWrongPhrase(scalar.getId(), OwnerProof.MAX_WRONG_PHRASES));
            throw invalid();
        }
        run("phrase entry", () -> phraseLocked(bound, scalar));
    }

    private void phraseLocked(OwnerRequest bound, OwnerProof scalar) {
        Instant now = IntakeCommandSupport.now();
        Locked locked = lock(bound);
        OwnerProof proof = lockProof(scalar.getId()).orElseThrow(OwnerConfirmationService::invalid);
        boolean samePhrase = proof.phraseOpen(now) && scalar.getPhraseHash().equals(proof.getPhraseHash());
        if (!samePhrase || liveProof(evaluator.read(locked.lead(), now), locked.request()).isEmpty()) {
            throw invalid();
        }
        proof.checkDone(now);
        proofs.save(proof);
        locked.row().recordChange(now);
        intakes.update(locked.row());
    }

    /** property-create intake spec 5.4: bound to this account, else 404 before any counter moves; an account in a staff role reads the same. */
    private OwnerRequest bound(String userId, String requestId) {
        OwnerRequest request = requests.findById(requestId).filter(item -> userId.equals(item.getTargetUserId()))
                .orElseThrow(OwnerConfirmationService::notFound);
        if (!users.ownerStanding(userId).eligible()) {
            throw notFound();
        }
        return request;
    }

    /** A-5: the counter commits by itself, so a refused command still counts; an expired or closed code is no wrong code. */
    private void requireCode(OwnerRequest request, String code) {
        Instant now = IntakeCommandSupport.now();
        if (!request.isOpen(now)) {
            throw invalid();
        }
        if (!IntakeCodes.matches(request.getId(), code, request.getCodeHash())) {
            run("wrong code", () -> requests.countWrongCode(request.getId(), OwnerRequest.MAX_WRONG_CODES, now));
            throw invalid();
        }
    }

    private void requirePassword(String userId, String password) {
        PasswordCheck check = users.checkPassword(userId, password);
        if (check.outcome() == PasswordCheck.Outcome.LOCKED) {
            throw new IntakeRefusedException(IntakeError.ACCOUNT_LOCKED);
        }
        if (check.outcome() != PasswordCheck.Outcome.OK) {
            throw new IntakeRefusedException(IntakeError.VALIDATION_FAILED, List.of(PASSWORD_FIELD));
        }
    }

    /**
     * property-create intake spec 4.6 steps 3, 4: the source of the request's row is still live and its creator still the
     * assignee. A row that meanwhile stands on evidence on paper takes no account's confirmation.
     */
    private static void requireUsable(OwnerRequest request, IntakeState state) {
        boolean live = isCurrent(state, request) && !state.onPaper()
                && CurrentRowPolicy.sourceLive(state.currentOrNull(), state.sourceFacts());
        if (!live || !request.getCreatedByUserId().equals(state.lead().assigneeOrNull())) {
            throw invalid();
        }
    }

    /** The proof of this request, when it is live on the current row of its lead. */
    private static Optional<OwnerProof> liveProof(IntakeState state, OwnerRequest request) {
        boolean live = isCurrent(state, request) && state.accountProofLive()
                && request.getId().equals(state.proofOrNull().getRequestId());
        return live ? Optional.of(state.proofOrNull()) : Optional.empty();
    }

    private static boolean isCurrent(IntakeState state, OwnerRequest request) {
        return state.currentOrNull() != null && state.currentOrNull().getId().equals(request.getIntakeId());
    }

    /** The state with no viewer: the owner side has none. Inside a transaction, as the ports ask. */
    private IntakeState stateOf(OwnerRequest request, Instant now) {
        String leadId = leadIdOf(request);
        return evaluator.read(leads.systemFacts(List.of(leadId)).get(leadId), now);
    }

    private String leadIdOf(OwnerRequest request) {
        return intakes.findById(request.getIntakeId()).map(InventoryIntake::getLeadId)
                .orElseThrow(OwnerConfirmationService::notFound);
    }

    /** property-create intake spec 5.3: lead, intake, request, each read again after its lock. */
    private Locked lock(OwnerRequest bound) {
        IntakeLead lead = leads.lockForShare(leadIdOf(bound)).orElseThrow(OwnerConfirmationService::notFound);
        lockWaits.boundWait();
        InventoryIntake row = intakes.lockById(bound.getIntakeId()).orElseThrow(OwnerConfirmationService::notFound);
        lockWaits.boundWait();
        OwnerRequest request = requests.lockById(bound.getId()).orElseThrow(OwnerConfirmationService::notFound);
        return new Locked(lead, row, request);
    }

    private Optional<OwnerProof> lockProof(String proofId) {
        lockWaits.boundWait();
        return proofs.lockById(proofId);
    }

    private void run(String command, Runnable work) {
        commands.run(command, () -> {
            work.run();
            return null;
        });
    }

    private static IntakeRefusedException invalid() {
        return new IntakeRefusedException(IntakeError.CONFIRMATION_INVALID);
    }

    private static IntakeRefusedException notFound() {
        return new IntakeRefusedException(IntakeError.NOT_FOUND);
    }

    private record Locked(IntakeLead lead, InventoryIntake row, OwnerRequest request) {
    }
}
