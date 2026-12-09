package vn.sunvibe.survey.core.application.service.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import vn.sunvibe.survey.core.application.shared.media.MediaWorkCounters;
import vn.sunvibe.survey.core.application.shared.external.media.ImageNormalizer;
import vn.sunvibe.survey.core.application.shared.external.media.MalwareScanner;
import vn.sunvibe.survey.core.domain.model.media.EvidenceCategory;
import vn.sunvibe.survey.core.domain.model.media.MediaJob;
import vn.sunvibe.survey.core.domain.model.media.MediaJobState;
import vn.sunvibe.survey.core.domain.model.media.MediaPlacement;
import vn.sunvibe.survey.core.domain.model.media.MediaStatus;
import vn.sunvibe.survey.core.domain.model.media.MediaStatusReason;
import vn.sunvibe.survey.core.domain.model.media.ProbeResult;
import vn.sunvibe.survey.core.domain.model.media.SourceFormat;
import vn.sunvibe.survey.core.domain.model.media.SurveyMedia;
import vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness;
import vn.sunvibe.survey.core.testsupport.InMemoryBodySpool;
import vn.sunvibe.survey.core.testsupport.MediaFixture;
import vn.sunvibe.survey.core.testsupport.MediaServiceHarness;

/**
 * The worker's handling of a processor rejection (survey-media spec 4.5, A-7): after a clean scan, each of the six
 * content reasons the processor may answer ends the photo REJECTED with the reason of the same name and finishes its
 * job. A pin of the processor's rejection path before and after the media clients move into the media library
 * (ADR-013 decision 2).
 */
class MediaProcessingWorkerRejectionTest {

    private static final byte[] SOURCE = "a jpeg source".getBytes(StandardCharsets.UTF_8);
    private static final String SHA = InMemoryBodySpool.sha256(SOURCE);
    private static final String SALE_A = MediaServiceHarness.SALE_A;

    private final MediaServiceHarness h = new MediaServiceHarness();
    private final String checklist = h.checklist(ChecklistServiceHarness.LEAD);
    /** A minute into the current clock hour, so the hourly counters of a test stay in one hour. */
    private final Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.HOURS).plusSeconds(60);
    private final CleanScanner scanner = new CleanScanner();
    private final RejectingNormalizer normalizer = new RejectingNormalizer();
    private final MediaProcessingWorker worker = new MediaProcessingWorker(h.jobs, h.media, h.sets, h.variants,
            h.base.checklists, h.store, scanner, normalizer, h.health, h.probes,
            new MediaWorkCounters(h.counters, h.transactions, () -> now), h.recorder, () -> now,
            () -> com.github.f4b6a3.ulid.UlidCreator.getMonotonicUlid().toString(), h.transactions);

    @BeforeEach
    void openIntake() {
        h.health.open(now);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNSUPPORTED_FORMAT", "UNREADABLE", "ANIMATED", "MOTION_PHOTO", "COMPOSITE_FILE",
            "TOO_MANY_PIXELS"})
    void runOnce_processorRejectsWithContentReason_photoRejectedWithThatReason(String name) {
        normalizer.reason = name;
        SurveyMedia photo = processing();

        assertTrue(worker.runOnce());

        assertEquals(MediaStatus.REJECTED, stored(photo).getStatus());
        assertEquals(name, stored(photo).getStatusReason().name());
        assertEquals(MediaJobState.DONE, job(photo).state());
    }

    /** A committed photo of SALE_A with its source in quarantine and a due PROCESS job. */
    private SurveyMedia processing() {
        h.sets.insertIgnoringExisting(checklist, now);
        SurveyMedia photo = SurveyMedia.create(MediaFixture.newId(), checklist, MediaServiceHarness.newKey(), 1,
                MediaPlacement.asset(), EvidenceCategory.EXTERIOR_ACCESS, null, SALE_A, SOURCE.length, SHA, now);
        String key = "quarantine/" + photo.getId() + "/01JATTEMPT0000000000000001";
        photo.claim(MediaFixture.TOKEN, key, now);
        photo.commit(key, SOURCE.length, now);
        h.media.put(photo);
        h.store.objects.put("QUARANTINE:" + key, SOURCE.clone());
        h.jobs.upsertProcess(photo.getId(), now, now);
        h.jobs.uploaders.put(photo.getId(), SALE_A);
        return h.media.stored(photo.getId()).orElseThrow();
    }

    private SurveyMedia stored(SurveyMedia photo) {
        return h.media.stored(photo.getId()).orElseThrow();
    }

    private MediaJob job(SurveyMedia photo) {
        return h.jobs.findByMedia(photo.getId()).get(0);
    }

    /** Every stream is clean. */
    private static final class CleanScanner implements MalwareScanner {

        @Override
        public ScanVerdict scan(InputStream content) {
            return ScanVerdict.CLEAN;
        }

        @Override
        public ProbeResult probe(Instant at) {
            return ProbeResult.PASSED;
        }
    }

    /** Detects JPEG and rejects every source with the reason named in {@code reason}. */
    private static final class RejectingNormalizer implements ImageNormalizer {

        String reason;

        @Override
        public Optional<SourceFormat> detect(InputStream source, long length) {
            return Optional.of(SourceFormat.JPEG);
        }

        @Override
        public NormalizeResult normalize(InputStream source, long length) {
            return new NormalizeResult.Rejected(MediaStatusReason.valueOf(reason));
        }

        @Override
        public ProbeResult probe() {
            return ProbeResult.PASSED;
        }

        @Override
        public String processorVersion() {
            return "test-9";
        }
    }
}
