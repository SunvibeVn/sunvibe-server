package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.external.user.OwnerStandingFacts;
import vn.sunvibe.property.core.application.shared.external.user.OwnerStandingPort;
import vn.sunvibe.property.core.application.shared.external.user.StaffContactPort;
import vn.sunvibe.property.core.application.shared.external.user.UserDirectoryPort;
import vn.sunvibe.property.core.application.usecase.intake.PropertyOwnerView;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.ownership.OwnerStanding;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.LandlordStandingFacts;
import vn.sunvibe.property.core.domain.policy.party.LandlordStandingPolicy;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Who owns a home today, whether that owner may be worked with, and the counter that a live proof of an owner carries: an
 * account's losses of sign-in, or a landlord record's stops (property-create paper-owner spec 4.1, 4.3, 4.9). An owner that is
 * not known is null and equals nobody. One owner and a set of owners read by the same rules; an exception of a port or a
 * repository reaches the caller.
 */
@Component
@RequiredArgsConstructor
class IntakeOwners {

    private static final String OWNER = "OWNER";
    private static final String MISSING_ANSWER = "A set read left out an id it was asked for.";

    private final InventoryReadRepository inventory;
    private final UserDirectoryPort users;
    private final OwnerStandingPort accounts;
    private final StaffContactPort staff;
    private final LandlordPartyDomainRepository parties;

    /** The owner of the home today; its OWNER rows are read only when it has no user owner. */
    OwnerRef ownerOf(InventoryReadRepository.PropertyFacts propertyOrNull) {
        if (propertyOrNull == null) {
            return null;
        }
        return OwnerRef.ofProperty(propertyOrNull.ownerId(), propertyOrNull.ownerId() != null ? List.of()
                : inventory.currentOwners(propertyOrNull.id(), IntakeCommandSupport.today(IntakeCommandSupport.now())));
    }

    /** {@link #ownerOf} of each of these properties, by property id; one whose owner is not known is absent. */
    Map<String, OwnerRef> ownersOf(Collection<String> propertyIds) {
        List<InventoryReadRepository.PropertyFacts> homes = inventory.properties(propertyIds);
        Map<String, List<OwnerRef>> holders = inventory.currentOwnersOf(homes.stream().filter(home -> home.ownerId() == null)
                .map(InventoryReadRepository.PropertyFacts::id).toList(), IntakeCommandSupport.today(IntakeCommandSupport.now()));
        Map<String, OwnerRef> known = new HashMap<>();
        for (InventoryReadRepository.PropertyFacts home : homes) {
            OwnerRef owner = OwnerRef.ofProperty(home.ownerId(), holders.getOrDefault(home.id(), List.of()));
            if (owner != null) {
                known.put(home.id(), owner);
            }
        }
        return known;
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
        return owner.isParty() ? stops(recordOf(owner)) : users.ownerStanding(owner.id()).signInLosses();
    }

    /** Whether the owner of a home may be worked with now. */
    OwnerStanding standing(OwnerRef ownerOrNull) {
        if (ownerOrNull == null) {
            return OwnerStanding.UNKNOWN;
        }
        if (!ownerOrNull.isParty()) {
            return ofAccount(users.ownerStanding(ownerOrNull.id()));
        }
        LandlordStandingFacts facts = recordOf(ownerOrNull);
        String phone = facts == null ? null : facts.phoneOrNull();
        return LandlordStandingPolicy.of(facts, phone == null ? null : staff.standings(Set.of(phone)).get(phone));
    }

    /**
     * The standing of a landlord record as if its phone were known to be no staff phone. Only a completion asks this: it asks
     * the phone by itself, after the versions (property-create paper-owner spec 4.4, 4.11).
     */
    OwnerStanding standingBesideThePhone(OwnerRef party) {
        return LandlordStandingPolicy.of(recordOf(party), false);
    }

    private LandlordStandingFacts recordOf(OwnerRef owner) {
        return parties.findStandings(List.of(LandlordPartyId.of(owner.id()))).stream().findFirst().orElse(null);
    }

    /**
     * The same for a set, each kind in one read: the accounts, the records, and the phones of the records that own a home. A
     * kind that nobody names is not asked.
     *
     * @param ownersOfHomes  asked by {@link Standings#ownerOfHome}
     * @param ownersOfProofs asked by {@link Standings#counterOf}
     */
    Standings standings(Set<OwnerRef> ownersOfHomes, Set<OwnerRef> ownersOfProofs) {
        Set<OwnerRef> all = new HashSet<>(ownersOfHomes);
        all.addAll(ownersOfProofs);
        List<String> accountIds = all.stream().filter(owner -> !owner.isParty()).map(OwnerRef::id).sorted().toList();
        List<LandlordPartyId> recordIds = all.stream().filter(OwnerRef::isParty).map(OwnerRef::id).sorted()
                .map(LandlordPartyId::of).toList();
        Map<String, LandlordStandingFacts> records = new HashMap<>();
        recordsOf(recordIds).forEach(facts -> records.put(facts.id(), facts));
        Set<String> phones = ownersOfHomes.stream().filter(OwnerRef::isParty).map(owner -> records.get(owner.id()))
                .filter(Objects::nonNull).map(LandlordStandingFacts::phoneOrNull).filter(Objects::nonNull)
                .collect(Collectors.toCollection(TreeSet::new));
        return new Standings(accountIds.isEmpty() ? Map.of() : accounts.ownerStandings(accountIds), records,
                phones.isEmpty() ? Map.of() : staff.standings(phones));
    }

    private List<LandlordStandingFacts> recordsOf(List<LandlordPartyId> ids) {
        return ids.isEmpty() ? List.of() : parties.findStandings(ids);
    }

    private static OwnerStanding ofAccount(OwnerStandingFacts facts) {
        return new OwnerStanding(facts.eligible(), false, facts.signInLosses());
    }

    private static int stops(LandlordStandingFacts factsOrNull) {
        return factsOrNull == null ? OwnerStanding.UNKNOWN.counter() : factsOrNull.stops();
    }

    /**
     * The answers of {@link IntakeOwners#standings}. An account that was left out ends the read, as it always has; a record
     * or a phone that was left out closes its homes.
     */
    record Standings(Map<String, OwnerStandingFacts> accounts, Map<String, LandlordStandingFacts> records,
                     Map<String, Boolean> staffPhones) {

        OwnerStanding ownerOfHome(OwnerRef ownerOrNull) {
            if (ownerOrNull == null) {
                return OwnerStanding.UNKNOWN;
            }
            if (!ownerOrNull.isParty()) {
                return ofAccount(account(ownerOrNull));
            }
            LandlordStandingFacts facts = records.get(ownerOrNull.id());
            String phone = facts == null ? null : facts.phoneOrNull();
            return LandlordStandingPolicy.of(facts, phone == null ? null : staffPhones.get(phone));
        }

        int counterOf(OwnerRef owner) {
            return owner.isParty() ? stops(records.get(owner.id())) : account(owner).signInLosses();
        }

        private OwnerStandingFacts account(OwnerRef owner) {
            OwnerStandingFacts answer = accounts.get(owner.id());
            if (answer == null) {
                throw new IllegalStateException(MISSING_ANSWER);
            }
            return answer;
        }

        /** The numbers of answers only: no id and no phone. */
        @Override
        public String toString() {
            return "Standings[accounts=" + accounts.size() + ", records=" + records.size() + "]";
        }
    }
}
