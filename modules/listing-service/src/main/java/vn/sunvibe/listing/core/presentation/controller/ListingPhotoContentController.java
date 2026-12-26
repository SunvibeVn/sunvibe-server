package vn.sunvibe.listing.core.presentation.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.listing.core.application.command.PhotoBodyInput;
import vn.sunvibe.listing.core.application.command.PhotoContentCommand;
import vn.sunvibe.listing.core.application.query.PhotoContentResult;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoContentUseCase;
import vn.sunvibe.listing.core.presentation.converter.ListingPhotoResponseConverter;
import vn.sunvibe.listing.core.presentation.dto.response.ListingPhotoItemResponse;
import vn.sunvibe.listing.core.presentation.resolver.ListingViewerResolver;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * The raw-bytes upload of a recorded listing photo (listing-publish US-3 AC-2; E06-S11 spec 4.3): no request-body
 * binding and no {@code consumes}, so a wrong media type reaches the use case's own answer; the stream goes on as it
 * arrives, and no transaction or connection is open while it moves (ADR-011). A refusal decided before the first byte is
 * read closes the connection, so the client does not go on sending; every later answer follows the body.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Listing")
// Only the assigned Sale, and only the photo's own uploader, which the use case checks
@PreAuthorize("hasAnyRole('SALE','SALE_LEADER')")
public class ListingPhotoContentController {

    /** The path {@link vn.sunvibe.shared.web.MediaContentPaths} knows, so its 401 and 403 close the connection too. */
    private static final String PATH = ListingController.PATH + "/{listingId}/photos/{photoId}/content";

    private static final String CONTENT_DIGEST = "Content-Digest";

    private final ListingPhotoContentUseCase contents;
    private final ListingViewerResolver viewers;
    private final ListingPhotoResponseConverter responses;

    /** listing-publish US-3 AC-2: the photo's bytes, once. */
    @PutMapping(PATH)
    @Operation(operationId = "uploadListingPhotoContent",
            summary = "Send the bytes of a recorded photo (its uploader, while the revision is a Draft)",
            description = "The raw file, exactly the recorded size and SHA-256. An answer decided from the headers or the"
                    + " photo's state, and a 401 or 403, comes at once and closes the connection. A network error means"
                    + " the state is unknown: read the photos before sending again.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/octet-stream",
                            schema = @Schema(type = "string", format = "binary"))),
            parameters = {
                    @Parameter(in = ParameterIn.HEADER, name = "Content-Length", required = true,
                            description = "Equal to the recorded sizeBytes, at most 20971520",
                            schema = @Schema(type = "integer", format = "int64")),
                    @Parameter(in = ParameterIn.HEADER, name = CONTENT_DIGEST, required = true,
                            description = "RFC 9530: sha-256=:<base64>:, equal to the recorded contentSha256",
                            schema = @Schema(type = "string"))
            })
    @ApiResponses({
            @ApiResponse(responseCode = "202", description = "The bytes were received; the photo is RECEIVED",
                    content = @Content(schema = @Schema(implementation = ListingPhotoItemResponse.class))),
            @ApiResponse(responseCode = "400", description = "MALFORMED_REQUEST: field Content-Length (missing or not the"
                    + " recorded size), Content-Digest (missing, malformed, not the recorded hash or not the body's) or"
                    + " body (it ended early, stopped or came too slowly)",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "FORBIDDEN: the caller holds neither SALE nor SALE_LEADER;"
                    + " the same for every id",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: the listing or its photo does not exist, an id is"
                    + " malformed, the caller does not hold the agreement's basis lead now or did not record the photo,"
                    + " or the photo was removed: one answer for all",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "MEDIA_UPLOAD_DISABLED, LISTING_ARCHIVED,"
                    + " CONCURRENT_MODIFICATION, REVISION_NOT_DRAFT, MEDIA_CONTENT_ALREADY_RECEIVED, MEDIA_UPLOAD_EXPIRED"
                    + " (record the photo again), MEDIA_UPLOAD_IN_PROGRESS, ADVERTISING_RIGHT_OFF (the unit may not be"
                    + " advertised now at all), PHOTO_PERMISSION_OFF (its photo consent is off),"
                    + " EXTERIOR_PERMISSION_OFF, PHOTO_SAME_AS_SURVEY (the file is a survey photo),"
                    + " PHOTO_SAME_AS_OTHER_PROPERTY (a listing of another property has received the file) or"
                    + " PHOTO_NOT_REUSABLE (the file is a photo that may not be used again)",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "413", description = "PAYLOAD_TOO_LARGE: Content-Length above 20 MiB",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "415", description = "MALFORMED_REQUEST (field Content-Type): only"
                    + " application/octet-stream",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "422", description = "PHOTO_DETAILS_REFUSED: capturedOn.TOO_EARLY or"
                    + " capturedOn.IN_FUTURE on the day the bytes were received",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "429", description = "RATE_LIMITED: field bodies (3 uploads of the caller at"
                    + " once)",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "MEDIA_SERVER_BUSY, MEDIA_INTAKE_PAUSED (listing takes no"
                    + " photo for the moment), MEDIA_STORE_UNAVAILABLE or CHANGE_IN_PROGRESS (another change holds the"
                    + " listing): the photo still waits for its bytes, send the same request again later",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<ListingPhotoItemResponse> upload(@PathVariable("listingId") String listingId,
                                                           @PathVariable("photoId") String photoId,
                                                           HttpServletRequest request,
                                                           HttpServletResponse response) throws IOException {
        TouchedStream body = new TouchedStream(request.getInputStream());
        try {
            PhotoContentResult result = contents.upload(new PhotoContentCommand(listingId, photoId),
                    new PhotoBodyInput(body, request.getContentType(), request.getContentLengthLong(),
                            request.getHeader(CONTENT_DIGEST)), viewers.current());
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(responses.toItem(result.photo()));
        } catch (RuntimeException refused) {
            if (!body.touched) {
                // listing-publish E06-S11 spec 4.3: nothing was read, so the connection closes after the answer
                response.setHeader(HttpHeaders.CONNECTION, "close");
            }
            throw refused;
        }
    }

    /** The request's body, which remembers whether anyone began to read it. */
    private static final class TouchedStream extends FilterInputStream {

        private boolean touched;

        TouchedStream(InputStream body) {
            super(body);
        }

        @Override
        public int read() throws IOException {
            touched = true;
            return super.read();
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            touched = true;
            return super.read(buffer, offset, length);
        }
    }
}
