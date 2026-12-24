package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.external.user.UserDirectoryPort;
import vn.sunvibe.property.core.application.usecase.intake.PropertyOwnerView;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;

import java.util.List;

/**
 * Who owns a home today, and the counter that a live proof of an owner carries: an account's losses of sign-in, or a landlord
 * record's stops (property-create paper-owner spec 4.1, 4.3). An owner that is not known is null and equals nobody.
 */
@Component
@RequiredArgsConstructor
class IntakeOwners {

    private static final String OWNER = "OWNER";
    /** Equal to no stored counter. */
    private static final int UNKNOWN = -1;

    private final InventoryReadRepository inventory;
    private final UserDirectoryPort users;

    /** The owner of the home today; its OWNER rows are read only when it has no user owner. */
    OwnerRef ownerOf(InventoryReadRepository.PropertyFacts propertyOrNull) {
        if (propertyOrNull == null) {
            return null;
        }
        return OwnerRef.ofProperty(propertyOrNull.ownerId(), propertyOrNull.ownerId() != null ? List.of()
                : inventory.currentOwners(propertyOrNull.id(), IntakeCommandSupport.today(IntakeCommandSupport.now())));
    }

    /** The owner of the home as its loaded ownership rows of today, of any relation, name it. */
    static OwnerRef ownerOf(InventoryReadRepository.PropertyFacts property,
                            List<InventoryReadRepository.HoldingFacts> holdings) {
        return OwnerRef.ofProperty(property.ownerId(), holdings.stream()
                .filter(holding -> OWNER.equals(holding.relationType())).map(InventoryReadRepository.HoldingFacts::owner)
                .toList());
    }

    /** The owner as property-service publishes it; null when it is not known. */
    static PropertyOwnerView published(OwnerRef ownerOrNull) {
        if (ownerOrNull == null) {
            return null;
        }
        return ownerOrNull.isParty() ? PropertyOwnerView.party(ownerOrNull.id()) : PropertyOwnerView.user(ownerOrNull.id());
    }

    /** The counter that a live proof of this owner carries now. */
    int counter(OwnerRef owner) {
        return owner.isParty() ? UNKNOWN : users.ownerStanding(owner.id()).signInLosses();
    }
}
