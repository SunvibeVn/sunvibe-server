package vn.sunvibe.listing.core.application.shared;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException.Reason;
import vn.sunvibe.listing.core.application.shared.external.property.UnitInventoryPort;
import vn.sunvibe.listing.core.application.shared.external.property.UnitPlacementFacts;
import vn.sunvibe.listing.core.application.shared.external.survey.SurveyPhotoContentPort;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Whether a file may become a photo of a listing for the unit (ADR-013 decision 1; listing-publish BR-5; E06-S12 spec
 * 3.5, 5.7; E06-S13 spec 3.5, 5.2): never when it is a survey photo or a copy of one, not when a listing for a unit of
 * another property holds it, and not when it is a photo that may not be used again. Any other file may serve several
 * listings of one property. It reads in the caller's transaction and locks nothing; a receipt asks behind the lock of the
 * content.
 */
@Component
@RequiredArgsConstructor
public class ListingPhotoDuplicates {

    private final ListingPhotoDomainRepository photos;
    private final SurveyPhotoContentPort survey;
    private final UnitInventoryPort units;

    /** Why the file may not be added to a listing for the unit; empty when it may. */
    public Optional<Reason> reasonAgainst(String unitId, String contentSha256) {
        if (survey.isSurveyPhoto(contentSha256)) {
            return Optional.of(Reason.PHOTO_SAME_AS_SURVEY);
        }
        List<String> holders = photos.findUnitsHoldingContent(contentSha256, unitId);
        if (!holders.isEmpty() && !shareProperty(unitId, holders)) {
            return Optional.of(Reason.PHOTO_SAME_AS_OTHER_PROPERTY);
        }
        // last, so it speaks only of a photo of the caller's own property: any other was refused above
        return photos.isContentBarred(contentSha256) ? Optional.of(Reason.PHOTO_NOT_REUSABLE) : Optional.empty();
    }

    /**
     * Whether property places every holder where it places the unit. A holder it does not know, or an unknown unit, is on
     * the refusing side. The unit is one of the first call's ids; the calls stop at the first holder elsewhere.
     */
    private boolean shareProperty(String unitId, List<String> holders) {
        List<String> first = holders.subList(0, Math.min(holders.size(), UnitInventoryPort.MAX_UNITS - 1));
        List<String> firstCall = new ArrayList<>(first);
        firstCall.addFirst(unitId);
        Map<String, String> properties = propertiesOf(firstCall);
        String own = properties.get(unitId);
        if (own == null || !allIn(own, first, properties)) {
            return false;
        }
        for (int from = first.size(); from < holders.size(); from += UnitInventoryPort.MAX_UNITS) {
            List<String> next = holders.subList(from, Math.min(from + UnitInventoryPort.MAX_UNITS, holders.size()));
            if (!allIn(own, next, propertiesOf(next))) {
                return false;
            }
        }
        return true;
    }

    private Map<String, String> propertiesOf(List<String> unitIds) {
        return units.placements(unitIds).stream()
                .collect(Collectors.toMap(UnitPlacementFacts::unitId, UnitPlacementFacts::propertyId));
    }

    private static boolean allIn(String propertyId, List<String> unitIds, Map<String, String> properties) {
        return unitIds.stream().allMatch(unitId -> propertyId.equals(properties.get(unitId)));
    }
}
