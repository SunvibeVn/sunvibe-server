package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The stop time of a home (property-create paper-owner spec 4.7): a call made before it says nothing about the home any more.
 * It runs in its caller's transaction, after the lock of the landlord record.
 */
@Component
@RequiredArgsConstructor
class LandlordStopChecks {

    /** The latest result of a lead on one home, as readiness reads it: completed last, then the higher id. */
    private static final Comparator<InventoryIntake> LATEST = Comparator.comparing(InventoryIntake::getCompletedAt)
            .thenComparing(InventoryIntake::getId);

    private final InventoryIntakeDomainRepository intakes;
    private final OwnerProofDomainRepository proofs;

    /** Empty when nobody stopped this home. */
    Optional<Instant> stopTimeOf(String propertyId) {
        List<InventoryIntake> completed = intakes.findCompletedByResult(propertyId);
        return latestStop(completed, proofs.findByIds(completed.stream().map(InventoryIntake::getProofId)
                .filter(Objects::nonNull).toList()));
    }

    /**
     * The latest withdrawal or correction among the proofs that each lead's latest result on the home names.
     *
     * @param completedOnHome the completed rows whose result is the home
     * @param named           the proofs these rows name, in any order
     */
    static Optional<Instant> latestStop(List<InventoryIntake> completedOnHome, List<OwnerProof> named) {
        Map<String, OwnerProof> byId = named.stream().collect(Collectors.toMap(OwnerProof::getId, Function.identity()));
        return completedOnHome.stream()
                .collect(Collectors.toMap(InventoryIntake::getLeadId, Function.identity(), BinaryOperator.maxBy(LATEST)))
                .values().stream().map(InventoryIntake::getProofId).filter(Objects::nonNull).map(byId::get)
                .filter(Objects::nonNull).map(OwnerProof::stoppedAtOrNull).filter(Objects::nonNull)
                .max(Comparator.naturalOrder());
    }
}
