package vn.sunvibe.survey.core.application.service.media;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.IOException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.survey.core.application.exception.media.MediaNotAvailableException;
import vn.sunvibe.survey.core.application.exception.media.MediaStoreUnavailableException;
import vn.sunvibe.survey.core.application.query.media.MediaRead;
import vn.sunvibe.survey.core.domain.model.media.EvidenceCategory;
import vn.sunvibe.survey.core.domain.model.media.MediaPlacement;
import vn.sunvibe.survey.core.domain.model.media.MediaVariant;
import vn.sunvibe.survey.core.domain.model.media.SurveyMedia;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness;
import vn.sunvibe.survey.core.testsupport.MediaFixture;
import vn.sunvibe.survey.core.testsupport.MediaServiceHarness;

/**
 * When a content read asks for a store probe (survey-media spec A-18; SV-106, MED-05): after a fault of the store, never
 * after a missing object or a stream this server ended itself. The read rules are tested over HTTP in the app module.
 */
class SurveyMediaReadServiceTest {

    private static final byte[] JPEG = {1, 2, 3};

    private final MediaServiceHarness h = new MediaServiceHarness();
    private final String checklist = h.checklist(ChecklistServiceHarness.LEAD);
    private final SurveyMedia photo = MediaFixture.ready(MediaFixture.awaitingOn(checklist,
            EvidenceCategory.EXTERIOR_ACCESS, MediaPlacement.asset(), MediaServiceHarness.SALE_A, MediaFixture.sha(1)));

    @BeforeEach
    void storePhoto() {
        h.media.put(photo);
        for (MediaVariant variant : photo.getVariants()) {
            h.store.putCreateOnly(Bucket.MEDIA, variant.storageKey(), new ByteArrayInputStream(JPEG), JPEG.length);
        }
    }

    @Test
    void read_givesTheBytes_noProbe() throws IOException {
        try (MediaRead read = open()) {
            assertArrayEquals(JPEG, read.content().readAllBytes());
        }

        assertEquals(0, h.probes.store);
    }

    @Test
    void storeFailsToOpen_503_asksForAStoreProbe() {
        h.store.failGets = true;

        assertThrows(MediaStoreUnavailableException.class, this::open);

        assertEquals(1, h.probes.store);
    }

    @Test
    void missingObject_409_noProbe() {
        h.store.objects.clear();

        assertThrows(MediaNotAvailableException.class, this::open);

        assertEquals(0, h.probes.store);
    }

    @Test
    void storeFailsWhileStreaming_asksForAStoreProbe() {
        h.store.breakReads = true;

        try (MediaRead read = open()) {
            assertThrows(IOException.class, () -> read.content().read(new byte[8]));
        }

        assertEquals(1, h.probes.store);
    }

    /** survey-media spec A-25: the watchdog ends the stream of a stalled client; the store did not fail. */
    @Test
    void streamAbortedByThisServer_noProbe() {
        h.store.breakReads = true;

        try (MediaRead read = open()) {
            read.abortContent();
            assertThrows(IOException.class, () -> read.content().read(new byte[8]));
        }

        assertEquals(0, h.probes.store);
    }

    /** The watchdog cannot tell who stalled: a stream it ends while the store is being read is the store's stall. */
    @Test
    void streamAbortedWhileTheStoreStalls_asksForAStoreProbe() {
        h.store.breakReads = true;

        try (MediaRead read = open()) {
            h.store.duringRead = read::abortContent;
            assertThrows(IOException.class, () -> read.content().read(new byte[8]));
        }

        assertEquals(1, h.probes.store);
    }

    private MediaRead open() {
        return h.reads.open(ChecklistServiceHarness.own(MediaServiceHarness.SALE_A), false, photo.getId().getValue(),
                VariantKind.FULL.name().toLowerCase(java.util.Locale.ROOT), null);
    }
}
