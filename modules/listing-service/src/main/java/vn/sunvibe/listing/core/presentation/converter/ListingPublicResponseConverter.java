package vn.sunvibe.listing.core.presentation.converter;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.query.ListingPublicCardView;
import vn.sunvibe.listing.core.application.query.ListingPublicListView;
import vn.sunvibe.listing.core.application.query.ListingPublicPreviewView;
import vn.sunvibe.listing.core.application.query.ListingPublicView;
import vn.sunvibe.listing.core.presentation.dto.response.ListingPublicCardResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingPublicListResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingPublicPreviewPhotoResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingPublicPreviewResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingPublicResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingTermsResponse;

import java.util.List;

/**
 * The anonymous answer's view to its DTO (listing-publish E06-S7 spec E06S7-D6): a pure function of its argument, the
 * terms and features in the staff schemas' shapes ({@link ListingResponseConverter#toTerms},
 * {@link ListingResponseConverter#toFeatures}).
 */
@Component
@RequiredArgsConstructor
public class ListingPublicResponseConverter {

    private final ListingResponseConverter responses;

    /** The view's photos are left out: the public answer has no field for them (listing-publish E06-S14 spec 4.2). */
    public ListingPublicResponse toResponse(ListingPublicView view) {
        return new ListingPublicResponse(view.code(), view.transactionType(), view.propertyTypeOrNull(),
                view.provinceCodeOrNull(), view.wardCodeOrNull(), view.urlWords(), view.provinceNameOrNull(),
                view.wardNameOrNull(), view.wardTypeOrNull(), view.bedrooms(), view.bathrooms(), view.areaSqm(),
                responses.toTerms(view.terms()), view.title(), view.description(),
                ListingResponseConverter.toFeatures(view.features()), view.liveOn(), view.lastConfirmedOn(),
                view.surveyVisitedOnOrNull());
    }

    /**
     * The public list's view to its DTO (listing-search E07-S13 spec E07S13-D6, D7): the cards in the view's order, each
     * card's rent and fees in the staff schemas' shapes, taken from {@link ListingResponseConverter#toTerms}.
     */
    public ListingPublicListResponse toListResponse(ListingPublicListView view) {
        List<ListingPublicCardResponse> cards = view.cards().stream().map(this::toCard).toList();
        return new ListingPublicListResponse(cards, view.count(), view.countCapped(), view.hasNext());
    }

    private ListingPublicCardResponse toCard(ListingPublicCardView card) {
        ListingTermsResponse terms = responses.toTerms(card.terms());
        return new ListingPublicCardResponse(card.code(), card.urlWords(), card.propertyTypeOrNull(),
                card.provinceNameOrNull(), card.wardNameOrNull(), card.wardTypeOrNull(), card.bedrooms(),
                card.bathrooms(), card.areaSqm(), terms.monthlyRent(), terms.mandatoryFees(), card.title(),
                card.lastConfirmedOn(), card.noSharedLandlord(), card.flexibleHours(), card.petsAllowed());
    }

    /** The staff preview's view to its DTO (E06S7-D9): the same shapes, absent where the revision holds none yet. */
    public ListingPublicPreviewResponse toResponse(ListingPublicPreviewView view) {
        return new ListingPublicPreviewResponse(view.revisionNo(), view.revisionStatus().name(),
                view.provinceNameOrNull(), view.wardNameOrNull(), view.code(), view.transactionType(),
                view.propertyTypeOrNull(), view.provinceCodeOrNull(), view.wardCodeOrNull(), view.bedroomsOrNull(),
                view.bathroomsOrNull(), view.areaSqmOrNull(),
                view.termsOrNull() == null ? null : responses.toTerms(view.termsOrNull()), view.titleOrNull(),
                view.descriptionOrNull(), ListingResponseConverter.toFeatures(view.features()), view.liveOnOrNull(),
                view.lastConfirmedOnOrNull(),
                view.photos().stream().map(photo -> new ListingPublicPreviewPhotoResponse(photo.photoId(), photo.cover(),
                        photo.captionOrNull())).toList(),
                view.photosTakenOnOrNull());
    }
}
