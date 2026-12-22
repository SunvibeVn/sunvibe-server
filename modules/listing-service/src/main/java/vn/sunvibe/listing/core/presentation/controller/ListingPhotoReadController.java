package vn.sunvibe.listing.core.presentation.controller;

import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.DisconnectedClientHelper;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.PhotoReadView;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoReadUseCase;
import vn.sunvibe.listing.core.presentation.resolver.ListingViewerResolver;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.shared.time.AppClock;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static vn.sunvibe.shared.exception.ApiErrorSupport.anyInChain;

/**
 * The staff read of a listing photo's images (listing BR-5, listing-publish BR-5, ADR-011 decision 2; E06-S13 spec 4.2,
 * 5.6): GET only, the whole image whatever {@code Range} says, never stored by the browser. A read that stands still or
 * runs past its deadline is ended and its stream of the store aborted; no transaction or connection is open while the
 * bytes move.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Listing")
// Who reads a revision reads its photos; which listing a SALE may read is checked in the use case
@PreAuthorize("hasAnyRole('SALE','SALE_LEADER','SALES_MANAGER','ADMIN','LISTING_REVIEWER')")
public class ListingPhotoReadController {

    /** The path {@link vn.sunvibe.shared.web.MediaContentPaths} knows, so its 401 and 403 close the connection too. */
    private static final String PATH = ListingController.PATH + "/{listingId}/photos/{photoId}/content/{variant}";

    private static final int PIECE = 64 * 1024;
    private static final long WATCH_MILLIS = 200;
    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "listing-photo-read-watchdog");
        thread.setDaemon(true);
        return thread;
    });

    private final ListingPhotoReadUseCase reads;
    private final ListingViewerResolver viewers;

    /** listing-publish BR-5, US-4: one image of a photo that some revision of the listing holds now. */
    @GetMapping(PATH)
    @Operation(operationId = "readListingPhotoContent",
            summary = "Read one image of a listing photo (whoever may read the listing)",
            description = "The whole JPEG; Range is ignored. A read counts in the caller's hourly budget of that image"
                    + " unless it is refused before the store is asked. After concurrency, MEDIA_SERVER_BUSY or"
                    + " MEDIA_STORE_UNAVAILABLE the same request may be sent again after Retry-After; after budget not"
                    + " before the next hour.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The image",
                    content = @Content(mediaType = MediaType.IMAGE_JPEG_VALUE,
                            schema = @Schema(type = "string", format = "binary"))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED: field variant (not thumbnail, preview or"
                    + " full)",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "FORBIDDEN: the caller holds none of SALE, SALE_LEADER,"
                    + " SALES_MANAGER, ADMIN, LISTING_REVIEWER; the same for every id",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: an id is malformed, the listing does not exist,"
                    + " the caller may not read it, or no revision of it holds the photo now: one answer for all",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "MEDIA_NOT_AVAILABLE: the photo is not READY, or its image is"
                    + " missing",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "429", description = "RATE_LIMITED: field concurrency (6 reads of the caller at"
                    + " once) or budget (the caller's reads of this image in the hour are used up)",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "MEDIA_SERVING_DISABLED (no image is served for now),"
                    + " MEDIA_SERVER_BUSY or MEDIA_STORE_UNAVAILABLE",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ErrorResponse.class)))
    })
    public void read(@PathVariable("listingId") String listingId, @PathVariable("photoId") String photoId,
                     @Parameter(schema = @Schema(type = "string", allowableValues = {"thumbnail", "preview", "full"}))
                     @PathVariable("variant") String variant,
                     HttpServletResponse response) throws IOException {
        reads.requireServing();
        try (PhotoReadView read = opened(listingId, photoId, variant, response)) {
            response.setStatus(HttpServletResponse.SC_OK);
            response.setContentType(MediaType.IMAGE_JPEG_VALUE);
            response.setContentLengthLong(read.length());
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setHeader("Content-Security-Policy", "default-src 'none'; sandbox");
            response.setHeader("Cross-Origin-Resource-Policy", "same-site");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
                    "inline; filename=\"photo-" + read.photoId() + ".jpg\"");
            stream(read, response.getOutputStream());
        }
    }

    /** E06-S13 spec 4.2: Spring would answer HEAD through the GET mapping, with a read of the store. It only refuses. */
    @Hidden
    @RequestMapping(path = PATH, method = RequestMethod.HEAD)
    public void head() throws HttpRequestMethodNotSupportedException {
        throw new HttpRequestMethodNotSupportedException("HEAD", List.of("GET"));
    }

    private PhotoReadView opened(String listingId, String photoId, String variant, HttpServletResponse response) {
        try {
            return reads.open(listingId, photoId, variant, viewers.current());
        } catch (ListingNotFoundException e) {
            // As every 404 of a content path: whoever guesses ids needs a new connection for each
            response.setHeader(HttpHeaders.CONNECTION, "close");
            throw e;
        }
    }

    /**
     * Copies the image to the client. A read is ended when no piece was written within its limit or its deadline has
     * passed, wherever its thread is blocked: the watchdog aborts the stream of the store, and this thread gives the place
     * of the read back when it returns. The client then sees an incomplete body. Package-private for its unit test.
     *
     * @throws IOException as the server threw it when the client went away; else one that names the photo only
     */
    static void stream(PhotoReadView read, OutputStream out) throws IOException {
        AtomicLong lastProgress = new AtomicLong(System.nanoTime());
        AtomicBoolean stopped = new AtomicBoolean();
        long noProgressNanos = read.noProgressLimit().toNanos();
        ScheduledFuture<?> watchdog = WATCHDOG.scheduleAtFixedRate(() -> {
            if (System.nanoTime() - lastProgress.get() > noProgressNanos || isPastDeadline(read)) {
                stopped.set(true);
                read.abort();
            }
        }, WATCH_MILLIS, WATCH_MILLIS, TimeUnit.MILLISECONDS);
        boolean whole = false;
        IOException writeFailure = null;
        try {
            InputStream in = read.content();
            byte[] piece = new byte[PIECE];
            for (int length = in.read(piece); length != -1; length = in.read(piece)) {
                if (stopped.get() || isPastDeadline(read)) {
                    throw new IOException("stopped");
                }
                try {
                    out.write(piece, 0, length);
                } catch (IOException e) {
                    writeFailure = e;
                    throw e;
                }
                lastProgress.set(System.nanoTime());
            }
            try {
                out.flush();
            } catch (IOException e) {
                writeFailure = e;
                throw e;
            }
            whole = true;
        } catch (IOException e) {
            if (e == writeFailure && !stopped.get() && isClientGone(e)) {
                throw e;
            }
            // The store or the server ended it: an error, whose own text may quote the store
            throw new IOException("The read of listing photo " + read.photoId() + " was stopped.");
        } finally {
            watchdog.cancel(false);
            if (!whole) {
                // The rest of the image is not fetched only to be thrown away
                read.abort();
            }
        }
    }

    private static boolean isPastDeadline(PhotoReadView read) {
        return AppClock.currentUTC().isAfter(read.deadline());
    }

    /** A write that timed out is a client the server gave up, not one that left. */
    private static boolean isClientGone(IOException e) {
        return DisconnectedClientHelper.isClientDisconnectedException(e)
                && !anyInChain(e, SocketTimeoutException.class::isInstance);
    }
}
