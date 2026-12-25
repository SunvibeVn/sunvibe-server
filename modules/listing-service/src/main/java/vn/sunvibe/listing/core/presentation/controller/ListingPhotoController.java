package vn.sunvibe.listing.core.presentation.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.listing.core.application.query.PhotoCreateResult;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoCommandUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoQueryUseCase;
import vn.sunvibe.listing.core.presentation.converter.ListingPhotoRequestConverter;
import vn.sunvibe.listing.core.presentation.converter.ListingPhotoResponseConverter;
import vn.sunvibe.listing.core.presentation.converter.ListingRequestConverter;
import vn.sunvibe.listing.core.presentation.dto.request.ListingPhotoArrangementRequest;
import vn.sunvibe.listing.core.presentation.dto.request.ListingPhotoCreateRequest;
import vn.sunvibe.listing.core.presentation.dto.response.ListingPhotoItemResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingPhotographersResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingRevisionPhotosResponse;
import vn.sunvibe.listing.core.presentation.resolver.ListingViewerResolver;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

/**
 * The photos of a listing's revisions in the staff workspace (listing-publish US-3, BR-5; E06-S11 spec 4.2, 4.4 to
 * 4.6, E06-S13 spec 4.1, 4.4): the record of a photo before its bytes, its removal, the order and the cover, the list, and the
 * staff a photo may name. The bytes come through {@link ListingPhotoContentController}, and the images made of them are
 * read through {@link ListingPhotoReadController}. Each operation carries its own role gate, which answers 403 for every
 * id; the assignee and the scope are checked in the use cases, with one 404 for anything the caller may not see (listing
 * BR-5, BR-16). The ids and the revision number are read as text, so a malformed one is that 404 too.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Listing")
public class ListingPhotoController {

    /** The photos of one revision: the create's path, which its body limit filters. */
    public static final String PATH = ListingController.PATH + "/{listingId}/revisions/{revisionNo}/photos";

    private static final String DRAFTER_ROLES = "FORBIDDEN: the caller holds neither SALE nor SALE_LEADER; the same for"
            + " every id";
    private static final String LISTING_STATE = "LISTING_ARCHIVED, CONCURRENT_MODIFICATION, REVISION_NOT_DRAFT";

    private final ListingPhotoCommandUseCase commands;
    private final ListingPhotoQueryUseCase queries;
    private final ListingViewerResolver viewers;
    private final ListingPhotoRequestConverter requests;
    private final ListingPhotoResponseConverter responses;

    /**
     * listing-publish US-3 AC-1, AC-2, AC-4: the assigned Sale records a photo of a Draft, then sends its bytes. The same
     * request sent again answers the same photo.
     */
    @PostMapping(PATH)
    @PreAuthorize("hasAnyRole('SALE','SALE_LEADER')")
    @Operation(operationId = "createListingPhoto",
            summary = "Record a photo of a Draft before its bytes are sent, while the unit's photo permission allows it",
            description = "At most 16 KiB of JSON. The photo waits for its bytes (uploadListingPhotoContent) until"
                    + " uploadDeadline. After a lost answer send the same request again: the same uploadKey with the same"
                    + " body answers the same photo with 200.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The same request was made before: the photo it recorded",
                    content = @Content(schema = @Schema(implementation = ListingPhotoItemResponse.class))),
            @ApiResponse(responseCode = "201", description = "Recorded; the photo is AWAITING_CONTENT",
                    content = @Content(schema = @Schema(implementation = ListingPhotoItemResponse.class))),
            @ApiResponse(responseCode = "400", description = "MALFORMED_REQUEST (the body cannot be read or a property is"
                    + " missing) or VALIDATION_FAILED (one entry per property that breaks its rule); answered before the"
                    + " role",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = DRAFTER_ROLES,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: the listing does not exist, an id or the revision"
                    + " number is malformed, the caller does not hold the agreement's basis lead now, or the listing has"
                    + " no such revision: one answer for all",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "MEDIA_UPLOAD_DISABLED, " + LISTING_STATE
                    + ", IDEMPOTENCY_KEY_REUSED (the uploadKey was used for another photo), ADVERTISING_RIGHT_OFF (the"
                    + " unit may not be advertised now at all), PHOTO_PERMISSION_OFF (its photo consent is off),"
                    + " EXTERIOR_PERMISSION_OFF, PHOTO_LIMIT_REACHED (20 photos), PHOTO_SAME_AS_SURVEY (the file is a"
                    + " survey photo), PHOTO_SAME_AS_OTHER_PROPERTY (a listing of another property has the file) or"
                    + " PHOTO_NOT_REUSABLE (the file is a photo that may not be used again)",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "413", description = "PAYLOAD_TOO_LARGE: the JSON body is larger than 16 KiB",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "415", description = "MALFORMED_REQUEST: the body is not JSON",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "422", description = "PHOTO_DETAILS_REFUSED, one entry per broken rule:"
                    + " capturedOn.IN_FUTURE, capturedOn.TOO_EARLY (more than 60 days ago),"
                    + " photographerId.NOT_ACTIVE_STAFF, caption.<RULE> (PHONE_NUMBER, EMAIL, LINK, SOCIAL_HANDLE,"
                    + " FORBIDDEN_WORD)",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "429", description = "RATE_LIMITED: field records (60 photos recorded in the last"
                    + " hour)",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "MEDIA_INTAKE_PAUSED: listing takes no new photo for the"
                    + " moment; or " + ListingController.CHANGE_IN_PROGRESS,
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<ListingPhotoItemResponse> create(@PathVariable("listingId") String listingId,
                                                           @PathVariable("revisionNo") String revisionNo,
                                                           @Valid @RequestBody ListingPhotoCreateRequest request) {
        PhotoCreateResult result = commands.create(requests.toCommand(listingId,
                ListingRequestConverter.revisionNoOrNull(revisionNo), request), viewers.current());
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(responses.toItem(result.photo()));
    }

    /**
     * listing-publish US-3, BR-5: out of the revision, never deleted; the photo permission is not asked. The Sale may say
     * that the photo breaks the photo rules. That word is read as text, since Spring's boolean also takes yes, on and 1.
     */
    @DeleteMapping(PATH + "/{photoId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('SALE','SALE_LEADER')")
    @Operation(operationId = "removeListingPhoto", summary = "Take a photo out of a Draft; its record is kept",
            description = "With breaksRules=true a photo whose bytes arrived is also marked: no copy of a revision takes it"
                    + " over, and its bytes are refused in every listing.")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "The photo is no longer in the revision"),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED: field breaksRules (neither true nor"
                    + " false); answered before the role"
                    + "; MALFORMED_REQUEST: the query cannot be read",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = DRAFTER_ROLES,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: the listing or the photo does not exist, an id or"
                    + " the revision number is malformed, the caller does not hold the agreement's basis lead now, or the"
                    + " revision does not hold the photo now: one answer for all",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = LISTING_STATE + " or MEDIA_UPLOAD_IN_PROGRESS (the photo's"
                    + " bytes are arriving)",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = ListingController.CHANGE_IN_PROGRESS,
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public void remove(@PathVariable("listingId") String listingId, @PathVariable("revisionNo") String revisionNo,
                       @PathVariable("photoId") String photoId,
                       @Parameter(description = "Whether the photo breaks the photo rules, so it is never used again",
                               schema = @Schema(type = "boolean", defaultValue = "false"))
                       @RequestParam(name = "breaksRules", required = false) @Pattern(regexp = "true|false")
                       String breaksRules) {
        commands.remove(requests.toRemoveCommand(listingId, ListingRequestConverter.revisionNoOrNull(revisionNo),
                photoId, breaksRules), viewers.current());
    }

    /** listing-publish US-3 AC-4, BR-5: the whole order and the cover at once; the photo permission is not asked. */
    @PutMapping(PATH + "/arrangement")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('SALE','SALE_LEADER')")
    @Operation(operationId = "arrangeListingPhotos", summary = "Set the order and the cover of a Draft's photos",
            description = "The list names every photo the Draft holds now, each once. The same request again writes"
                    + " nothing. A cover outside the list is answered as field coverListed.")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "The Draft has this order and this cover"),
            @ApiResponse(responseCode = "400", description = "MALFORMED_REQUEST (the body cannot be read or a property is"
                    + " missing) or VALIDATION_FAILED (photoIds, coverPhotoId, coverListed); answered before the role",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = DRAFTER_ROLES,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: the listing does not exist, its id or the revision"
                    + " number is malformed, the caller does not hold the agreement's basis lead now, or the listing has"
                    + " no such revision: one answer for all",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = LISTING_STATE + " or PHOTO_LIST_CHANGED (the list is not"
                    + " exactly the photos the Draft holds now; nothing was changed)",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = ListingController.CHANGE_IN_PROGRESS,
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public void arrange(@PathVariable("listingId") String listingId, @PathVariable("revisionNo") String revisionNo,
                        @Valid @RequestBody ListingPhotoArrangementRequest request) {
        commands.arrange(requests.toArrangeCommand(listingId, ListingRequestConverter.revisionNoOrNull(revisionNo),
                request), viewers.current());
    }

    /** listing-publish US-3 AC-1, AC-4 (E06-S11 spec 4.5): the gate and scope of the revision read. */
    @GetMapping(PATH)
    @PreAuthorize("hasAnyRole('SALE','SALE_LEADER','SALES_MANAGER','ADMIN','LISTING_REVIEWER')")
    @Operation(operationId = "getListingRevisionPhotos",
            summary = "A revision's photos, what the photo permission allows and whether the caller may add one now")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The photos in the Sale's order, without their images, which"
                    + " readListingPhotoContent serves"),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "FORBIDDEN: the caller holds none of SALE, SALE_LEADER,"
                    + " SALES_MANAGER, ADMIN, LISTING_REVIEWER; the same for every id",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: the listing does not exist, an id or the"
                    + " revision number is malformed, the caller may not read the listing, or it has no such revision:"
                    + " one answer for all",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ListingRevisionPhotosResponse revisionPhotos(@PathVariable("listingId") String listingId,
                                                        @PathVariable("revisionNo") String revisionNo) {
        return responses.toRevisionPhotos(queries.revisionPhotos(listingId,
                ListingRequestConverter.revisionNoOrNull(revisionNo), viewers.current()));
    }

    /** listing-publish US-3 AC-2 (E06-S11 spec 4.6): ids and names of active staff, for the assigned Sale's form only. */
    @GetMapping(ListingController.PATH + "/{listingId}/photographers")
    @PreAuthorize("hasAnyRole('SALE','SALE_LEADER')")
    @Operation(operationId = "getListingPhotographers",
            summary = "The active staff a photo of the listing may name as its photographer")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "In name order, at most 500: the user id and the display"
                    + " name only"),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = DRAFTER_ROLES,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: the listing does not exist, the id is malformed,"
                    + " or the caller does not hold the agreement's basis lead now: one answer for all three",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ListingPhotographersResponse photographers(@PathVariable("listingId") String listingId) {
        return responses.toPhotographers(queries.photographers(listingId, viewers.current()));
    }
}
