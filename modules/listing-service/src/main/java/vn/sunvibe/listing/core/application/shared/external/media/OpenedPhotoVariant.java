package vn.sunvibe.listing.core.application.shared.external.media;

import java.io.InputStream;

/**
 * One processed copy of a photo, opened in the store (listing-publish E06-S13 spec 5.3, 5.6): whoever opened it closes
 * the stream, which gives its connection back.
 *
 * @param length how many bytes the whole copy has
 * @param abort  ends the stream at once, without reading what is left of it
 */
public record OpenedPhotoVariant(InputStream content, long length, Runnable abort) {
}
