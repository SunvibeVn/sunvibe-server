package vn.sunvibe.survey.core.infrastructure.media.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.util.List;

import org.junit.jupiter.api.Test;

import vn.sunvibe.survey.core.application.shared.external.media.MediaObjectStore.Bucket;
import vn.sunvibe.survey.core.application.shared.external.media.MediaObjectStore.ObjectPage;
import vn.sunvibe.survey.core.application.shared.external.media.StoreUnavailableException;

/**
 * The store while {@code app.survey.media.store=none} (survey-media spec A-1): every call answers unavailable with
 * STORE_NOT_CONFIGURED, and a listing is an empty page with nothing more. A pin of the unconfigured store before and
 * after the media clients move into the media library (ADR-013 decision 2).
 */
class UnconfiguredMediaObjectStoreTest {

    private final UnconfiguredMediaObjectStore store = new UnconfiguredMediaObjectStore();

    @Test
    void putCreateOnly_unconfigured_throwsNotConfigured() {
        StoreUnavailableException e = assertThrows(StoreUnavailableException.class,
                () -> store.putCreateOnly(Bucket.QUARANTINE, "k", new ByteArrayInputStream(new byte[1]), 1));

        assertEquals("STORE_NOT_CONFIGURED", e.code());
    }

    @Test
    void get_unconfigured_throwsNotConfigured() {
        StoreUnavailableException e = assertThrows(StoreUnavailableException.class,
                () -> store.get(Bucket.MEDIA, "k"));

        assertEquals("STORE_NOT_CONFIGURED", e.code());
    }

    @Test
    void getForServing_unconfigured_throwsNotConfigured() {
        StoreUnavailableException e = assertThrows(StoreUnavailableException.class,
                () -> store.getForServing("k"));

        assertEquals("STORE_NOT_CONFIGURED", e.code());
    }

    @Test
    void delete_unconfigured_throwsNotConfigured() {
        StoreUnavailableException e = assertThrows(StoreUnavailableException.class,
                () -> store.delete(Bucket.MEDIA, "k"));

        assertEquals("STORE_NOT_CONFIGURED", e.code());
    }

    @Test
    void probe_unconfigured_throwsNotConfigured() {
        StoreUnavailableException e = assertThrows(StoreUnavailableException.class,
                () -> store.probe(Bucket.MEDIA));

        assertEquals("STORE_NOT_CONFIGURED", e.code());
    }

    @Test
    void list_unconfigured_answersEmptyPageWithoutMore() {
        ObjectPage page = store.list(Bucket.MEDIA, "media/", null, 10);

        assertEquals(List.of(), page.objects());
        assertFalse(page.truncated());
    }
}
