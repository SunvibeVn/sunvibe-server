package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.domain.model.property.enums.AssetType;
import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.CaseSignal;
import vn.sunvibe.property.core.domain.model.intake.CaseStatus;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.policy.intake.AddressNormalizer;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.CaseFacts;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.Reading;
import vn.sunvibe.property.core.domain.policy.intake.DuplicateSignal;
import vn.sunvibe.property.core.domain.policy.intake.DuplicateSignal.Place;
import vn.sunvibe.property.core.domain.policy.intake.PairKey;
import vn.sunvibe.property.core.domain.policy.intake.SurveyedPlacePolicy;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.property.core.domain.repository.IntakeUnitMappingDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository.PropertyFacts;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository.UnitFacts;
import vn.sunvibe.property.core.domain.repository.LinkedPlaceRow;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The duplicate gate (property-create intake spec 4.10, property-create BR-21). It runs over every property of the ward, whoever owns it, by
 * scalar read, at its stored place and where the leads of its completed links were surveyed, and over the live competing
 * intakes, read with no viewer: a Sale's own view would hide them. The insert is safe outside any ward lock: the pair key stands
 * alone, and the row read after it decides.
 */
@Component
@RequiredArgsConstructor
public class IntakeDuplicateGate {

    private final InventoryReadRepository inventory;
    private final InventoryIntakeDomainRepository intakes;
    private final DuplicateCaseDomainRepository cases;
    private final IntakeUnitMappingDomainRepository mappings;
    private final IntakeEvaluator evaluator;
    private final IdGenerator<String> ulidGenerator;
    private final LockWaitPort lockWaits;

    /**
     * A create target or completion.
     *
     * @param wardName the ward of the source, which matches a legacy row by name
     * @return whether a case now holds the row in CASE_OPEN
     * @throws IntakeRefusedException INTAKE_CREATE_NOT_ALLOWED when a decided pair forces a property on this row
     */
    public boolean holdsCreate(InventoryIntake row, String wardName, Instant now) {
        Place place = SurveyedPlacePolicy.placeOf(row);
        boolean held = asks(row, place, homesThere(row, place, wardName), now);
        for (InventoryIntake other : intakes.findOpenOfWard(row.getSource().wardCode())) {
            if (!other.getId().equals(row.getId()) && DuplicateSignal.hit(place, SurveyedPlacePolicy.placeOf(other)).isPresent()
                    && evaluator.sideLive(other)) {
                String scope = row.scopeHash();
                String otherScope = other.scopeHash();
                held |= answer(row.getId(), DuplicateCase.open(ulidGenerator.generateId(), row.getId(), null, other.getId(),
                        PairKey.intakes(row.getId(), scope, other.getId(), otherScope), scope, otherScope, CaseSignal.INTAKE, now));
            }
        }
        return held;
    }

    /**
     * A home that stands where an intake was surveyed.
     *
     * @param places  those of its places that are there, without codes: the stored one first, then the surveyed ones by intake id
     * @param linkIds every link of the home (property-create intake spec 4.10, SP-2), whichever place is there
     */
    private record Home(String propertyId, List<Place> places, List<String> linkIds) {
    }

    /**
     * The homes at the place of this row (property-create intake spec 4.10, SP-1): those of the ward in the order of its list, then
     * by id those that the list does not hold and a completed link of the ward names.
     */
    private List<Home> homesThere(InventoryIntake row, Place place, String wardName) {
        String ward = row.getSource().wardCode();
        Map<String, List<LinkedPlaceRow>> links = intakes.findLinkedPlacesOfWard(ward).stream()
                .collect(Collectors.groupingBy(LinkedPlaceRow::propertyId, TreeMap::new, Collectors.toList()));
        List<Home> homes = new ArrayList<>();
        for (PropertyFacts property : inventory.propertiesOfWard(ward, AddressNormalizer.normalize(wardName))) {
            List<LinkedPlaceRow> ofTheHome = links.remove(property.id());
            homes.add(home(row, place, property.id(), Stream.of(storedPlace(property)), ofTheHome == null ? List.of() : ofTheHome));
        }
        links.forEach((propertyId, ofTheHome) -> homes.add(home(row, place, propertyId, Stream.empty(), ofTheHome)));
        return homes.stream().filter(home -> !home.places().isEmpty()).toList();
    }

    private static Home home(InventoryIntake row, Place place, String propertyId, Stream<Place> stored,
                             List<LinkedPlaceRow> ofTheHome) {
        List<LinkedPlaceRow> links = SurveyedPlacePolicy.links(row, ofTheHome);
        return new Home(propertyId, Stream.concat(stored, links.stream().map(SurveyedPlacePolicy::placeOf))
                .filter(there -> DuplicateSignal.samePlace(place, there)).toList(), links.stream().map(LinkedPlaceRow::intakeId).toList());
    }

    /** Whether a case with one of these homes holds the row now. A home gets one case, however many of its places hit. */
    private boolean asks(InventoryIntake row, Place place, List<Home> homes, Instant now) {
        boolean held = false;
        SetRead<String, Set<String>> codes = codes(place, homes);
        for (int index = 0; index < homes.size(); index++) {
            Home home = homes.get(index);
            Optional<CaseSignal> signal = signal(place, home, codes);
            if (signal.isPresent()) {
                String scope = row.scopeHash();
                held |= answer(row.getId(), DuplicateCase.open(ulidGenerator.generateId(), row.getId(), home.propertyId(), null,
                        PairKey.property(home.propertyId(), row.getId(), scope, home.linkIds()), scope, null, signal.get(), now));
                // The answer may have waited for a lock, and a code may have been stored meanwhile
                codes = codes(place, homes.subList(index + 1, homes.size()));
            }
        }
        return held;
    }

    /** The signal of the first place that hits; the codes are those of the home, wherever it was surveyed. */
    private static Optional<CaseSignal> signal(Place place, Home home, SetRead<String, Set<String>> codes) {
        return home.places().stream()
                .map(there -> DuplicateSignal.hit(place, DuplicateSignal.needsEqualCode(place, there)
                        ? there.withCodes(codes.find(home.propertyId()).orElse(Set.of())) : there))
                .flatMap(Optional::stream).findFirst();
    }

    /**
     * A link whose place differs from the source's opens a case, because one asset can be typed two ways (property-create intake spec 4.7).
     * It opens none where a manager has ruled that this intake is the home as it is stored (4.10, SP-6).
     *
     * @param ofTheRow the cases of the row on its selection, read under the locks of the command
     * @return whether a case now holds the row in CASE_OPEN
     */
    public boolean holdsLink(InventoryIntake row, List<CaseFacts> ofTheRow, String propertyId, Instant now) {
        if (CasePolicy.forcedByRulingOnHome(ofTheRow, propertyId)) {
            return false;
        }
        PropertyFacts property = inventory.property(propertyId)
                .orElseThrow(() -> new IntakeRefusedException(IntakeError.LINK_MAPPING_INVALID));
        if (DuplicateSignal.samePlace(SurveyedPlacePolicy.placeOf(row), storedPlace(property))) {
            return false;
        }
        String scope = row.scopeHash();
        return answer(row.getId(), DuplicateCase.open(ulidGenerator.generateId(), row.getId(), propertyId, null,
                PairKey.linkPlace(propertyId, row.getId(), scope), scope, null, CaseSignal.LINK_PLACE, now));
    }

    /**
     * The intakes that this one keeps waiting while it is about to become a link onto this home (property-create intake spec 4.10,
     * SP-5): each stands with it in a case that nobody has ruled. Not one that a manager has given a home already, because it can
     * only link now, and not one that this home is asked about already. Read before the link is stored, because that ends the cases.
     */
    public List<InventoryIntake> waitingFor(InventoryIntake link, String propertyId) {
        return evaluator.caseFacts(link).stream()
                .filter(facts -> !facts.row().onProperty() && CasePolicy.read(facts) == Reading.OPEN)
                .map(facts -> link.getId().equals(facts.row().getIntakeId()) ? facts.row().getCandidateIntakeId()
                        : facts.row().getIntakeId())
                .map(this::intake).filter(waiting -> casesOfNow(waiting)
                        .noneMatch(item -> asksAbout(item, propertyId) || givesAHome(item, link))).toList();
    }

    /** The cases in which this intake is the one that waits, with its selection of now; without their sides. */
    private Stream<DuplicateCase> casesOfNow(InventoryIntake waiting) {
        String scope = waiting.scopeHash();
        return cases.findForIntake(waiting.getId()).stream().filter(item -> CasePolicy.waitingIntake(item).equals(waiting.getId())
                && CasePolicy.waitingScope(item).equals(scope));
    }

    private static boolean asksAbout(DuplicateCase item, String propertyId) {
        return item.getStatus() == CaseStatus.OPEN && propertyId.equals(item.getCandidatePropertyId());
    }

    /** A ruling names a home itself, or by the result of the intake that goes on; the link is about to have one. */
    private boolean givesAHome(DuplicateCase item, InventoryIntake link) {
        return item.decidedAs(CaseOutcome.SAME_ASSET) && (item.onProperty() || item.getProceedingIntakeId().equals(link.getId())
                || intake(item.getProceedingIntakeId()).getStatus() == IntakeStatus.COMPLETED);
    }

    private InventoryIntake intake(String intakeId) {
        return intakes.findById(intakeId)
                .orElseThrow(() -> new IllegalStateException("A case names a row that does not exist."));
    }

    /**
     * Asks this home for each of these intakes as if it had asked for a create itself, once the link and its codes are stored
     * (property-create intake spec 4.10, SP-5). It changes no intake: a case holds whoever stands in it.
     */
    public void askLinkedHome(String propertyId, List<InventoryIntake> waiting, Instant now) {
        if (waiting.isEmpty()) {
            return;
        }
        PropertyFacts property = inventory.property(propertyId).orElseThrow();
        List<LinkedPlaceRow> links = intakes.findLinkedPlacesOfHomes(List.of(propertyId));
        for (InventoryIntake row : waiting) {
            Place place = SurveyedPlacePolicy.placeOf(row);
            asks(row, place, List.of(home(row, place, propertyId, Stream.of(storedPlace(property)), links)), now);
        }
    }

    /** property-create intake spec 4.10: no row is no hit, because the other side may have just left; a stored row answers by how it reads now. */
    private boolean answer(String intakeId, DuplicateCase fresh) {
        // Waits for a command that is storing the same pair
        lockWaits.boundWait();
        cases.insertIfAbsent(fresh);
        return cases.findLiveByPairKey(fresh.getPairKey()).map(stored -> holds(intakeId, stored)).orElse(false);
    }

    private boolean holds(String intakeId, DuplicateCase stored) {
        Reading reading = IntakeEvaluator.readingFor(intakeId, evaluator.caseFacts(stored));
        if (reading == Reading.FORCED && stored.getSignal() != CaseSignal.LINK_PLACE) {
            throw new IntakeRefusedException(IntakeError.INTAKE_CREATE_NOT_ALLOWED);
        }
        return reading == Reading.OPEN || reading == Reading.WAITING;
    }

    /** The codes of those homes whose signal needs one at any of their places, read together when the first of them is asked for. */
    private SetRead<String, Set<String>> codes(Place place, List<Home> homes) {
        SetRead<String, Set<String>> codes = new SetRead<>(this::readCodes);
        homes.stream().filter(home -> home.places().stream().anyMatch(there -> DuplicateSignal.needsEqualCode(place, there)))
                .map(Home::propertyId).forEach(codes::name);
        return codes;
    }

    private Map<String, Set<String>> readCodes(List<String> propertyIds) {
        List<UnitFacts> units = inventory.unitsOfEach(propertyIds).values().stream().flatMap(List::stream).toList();
        Map<String, Set<String>> codes = new HashMap<>();
        units.forEach(unit -> codes.computeIfAbsent(unit.propertyId(), id -> new HashSet<>()).add(unit.code()));
        Map<String, String> homeOfUnit = units.stream().collect(Collectors.toMap(UnitFacts::id, UnitFacts::propertyId));
        // The canonical unit of a result carries the code of the property; the surveyed code stays in its mapping (D5-14)
        mappings.findByUnitIds(homeOfUnit.keySet())
                .forEach(mapping -> codes.get(homeOfUnit.get(mapping.unitId())).add(mapping.spaceCode()));
        return codes;
    }

    /** A legacy row has no normalized address, and an odd asset type must not fail the ward: it reads as no type. */
    private static Place storedPlace(PropertyFacts property) {
        String address = property.addressNormOrNull() != null ? property.addressNormOrNull()
                : AddressNormalizer.normalize(property.street());
        return new Place(assetType(property.assetTypeOrNull()), address, property.latitude(), property.longitude(), Set.of());
    }

    private static AssetType assetType(String code) {
        return Arrays.stream(AssetType.values()).filter(type -> type.name().equals(code)).findFirst().orElse(null);
    }
}
