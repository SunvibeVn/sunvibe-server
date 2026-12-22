package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import vn.sunvibe.media.common.VariantKind;

/**
 * No database connection is held while an image goes to the client (ADR-011 decision 2, ADR-012 decision 8;
 * listing-publish E06-S13 spec 5.6): the request's own thread writes the body, so what is bound to it when the store is
 * asked and when the first byte is read says it for the whole answer. The pool's own count is not asked, since background
 * jobs use the same pool. Needs Docker.
 */
class ListingPhotoReadOpenInViewTest extends ListingPhotoApiTestBase {

	@Override
	String phonePrefix() {
		return "0831";
	}

	@Test
	void content_streaming_noConnectionHeld() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = readyPhoto(listingId);
		List<BoundToThread> nothingBound = new ArrayList<>();

		for (VariantKind kind : VariantKind.values()) {
			assertImage(sale, listingId, photoId, kind);
			nothingBound.add(new BoundToThread("open", false, false));
			nothingBound.add(new BoundToThread("first byte", false, false));
		}

		assertEquals(nothingBound, photoStore.imageReads());
	}
}
