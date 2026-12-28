package vn.sunvibe.property.core.domain.policy.intake;

import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.SelectedSpace;
import vn.sunvibe.property.core.domain.policy.intake.DuplicateSignal.Place;
import vn.sunvibe.property.core.domain.repository.LinkedPlaceRow;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The links of a home and the places they bring (property-create intake spec 4.10, SP-1, SP-2). A home stands at its stored
 * place and at the surveyed place of every completed link onto it. The gate, the key of a pair, the page of a case and the
 * rules about who may rule all ask here, so they mean one set.
 */
public final class SurveyedPlacePolicy {

    private SurveyedPlacePolicy() {
    }

    /**
     * The links that count for an intake that is compared with this home: those in its ward, without its own, by intake id.
     * Whatever became of a link since does not matter, because the question is where the home has been seen.
     *
     * @param ofTheHome the completed links onto one home
     */
    public static List<LinkedPlaceRow> links(InventoryIntake asking, Collection<LinkedPlaceRow> ofTheHome) {
        return ofTheHome.stream()
                .filter(link -> link.wardCode().equals(asking.getSource().wardCode()) && !link.intakeId().equals(asking.getId()))
                .sorted(Comparator.comparing(LinkedPlaceRow::intakeId)).toList();
    }

    /** Whether the link was surveyed at the place of this intake. */
    public static boolean atPlace(InventoryIntake asking, LinkedPlaceRow link) {
        return DuplicateSignal.samePlace(placeOf(asking), placeOf(link));
    }

    /** The place at which an intake was surveyed, with the codes it selected. */
    public static Place placeOf(InventoryIntake row) {
        return new Place(row.getAssetType(), row.getSource().addressNorm(), row.getSource().latitude(),
                row.getSource().longitude(), row.getSelection().stream().map(SelectedSpace::code).collect(Collectors.toSet()));
    }

    /** The same for a link, without codes: those are the home's, because what one link brought counts at the place of another too. */
    public static Place placeOf(LinkedPlaceRow link) {
        return new Place(link.assetType(), link.addressNorm(), link.latitudeOrNull(), link.longitudeOrNull(), Set.of());
    }
}
