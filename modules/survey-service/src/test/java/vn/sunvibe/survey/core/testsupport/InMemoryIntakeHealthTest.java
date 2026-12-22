package vn.sunvibe.survey.core.testsupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import vn.sunvibe.survey.core.domain.model.media.PauseReason;

/**
 * The fake is written by the media scheduler's threads while a test thread reads it (SV-378): a started worker beats
 * once per run, from every worker thread.
 */
class InMemoryIntakeHealthTest {

    private static final Instant NOW = Instant.parse("2026-12-22T00:00:00Z");

    private final InMemoryIntakeHealth health = new InMemoryIntakeHealth().open(NOW);

    @Test
    void calls_aWorkerBeatsWhileATestReadsThem_theReadSeesOneStateAndDoesNotFail() throws Exception {
        health.read();
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch beaten = new CountDownLatch(1);
        Thread worker = new Thread(() -> {
            awaitQuietly(reading);
            health.beatWorker(NOW);
            beaten.countDown();
        });
        worker.start();

        boolean noFailure = health.calls.stream().noneMatch(call -> {
            reading.countDown();
            awaitQuietly(beaten);
            return call.startsWith("failure:");
        });

        worker.join(10_000);
        assertTrue(noFailure);
        assertEquals(List.of("read", "workerBeat"), health.calls);
    }

    @Test
    void recordFailure_fromManyThreadsAtOnce_losesNoCallAndNoFailure() throws Exception {
        int threads = 8;
        int each = 2_000;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<?>> writers = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                writers.add(executor.submit(() -> {
                    awaitQuietly(go);
                    for (int n = 0; n < each; n++) {
                        health.recordFailure(PauseReason.PROCESSOR, false, NOW);
                    }
                }));
            }
            go.countDown();
            for (Future<?> writer : writers) {
                writer.get(30, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }

        assertEquals(threads * each, health.calls.size());
        assertEquals(threads * each, health.row.failureSeq());
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS), "within 10 s");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
