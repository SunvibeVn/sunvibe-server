package vn.sunvibe.shared.generator.id;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The ids of SV-460 (a clock that is set back) and SV-100 (the node id). */
class SnowflakeIdGeneratorTest {

    private static final long NOW = Instant.parse("2026-12-26T05:00:00Z").toEpochMilli();
    /** What io.github.kronst snowflake-id-core 1.0.0, the library used before, gave for node 1 at NOW as its first id. */
    private static final long FIRST_ID_AT_NOW = (NOW - 1288834974657L) << 22 | 1L << 17 | 1L << 12;

    private long clock = NOW;

    private SnowflakeIdGenerator generator(int nodeId, long highestStoredId) {
        return new SnowflakeIdGenerator(nodeId, highestStoredId, () -> clock);
    }

    @Test
    void generateId_sameMillisecond_countsUp_nextMillisecondStartsAgain() {
        SnowflakeIdGenerator ids = generator(1, 0);

        assertEquals(List.of(FIRST_ID_AT_NOW, FIRST_ID_AT_NOW + 1), List.of(ids.generateId(), ids.generateId()));
        clock++;
        assertEquals(FIRST_ID_AT_NOW + (1L << 22), ids.generateId());
    }

    /** The clock back by a little and by a lot: every id is given, and each is larger than the one before. */
    @ParameterizedTest
    @ValueSource(longs = {1, 1_200, 3_600_000, 31_536_000_000L})
    void generateId_clockSetBack_idsGoOnAndGrow(long back) {
        SnowflakeIdGenerator ids = generator(1, 0);
        long last = ids.generateId();

        clock -= back;
        for (int i = 0; i < 10_000; i++) {
            long id = ids.generateId();
            assertTrue(id > last, "id " + i);
            last = id;
        }

        clock = NOW + 60_000;
        assertEquals(FIRST_ID_AT_NOW + (60_000L << 22), ids.generateId());
    }

    /** More ids than a millisecond holds: the next ones take the following millisecond, and the node id stays. */
    @Test
    void generateId_moreThanAMillisecondHolds_goesOnInTheNext() {
        SnowflakeIdGenerator ids = generator(1, 0);

        List<Long> given = LongStream.range(0, 4_097).mapToObj(i -> ids.generateId()).toList();

        assertEquals(FIRST_ID_AT_NOW + 4_095, given.get(4_095));
        assertEquals(FIRST_ID_AT_NOW + (1L << 22), given.get(4_096));
    }

    /** A restart while the clock is still behind: the new process goes on after the highest id the database holds. */
    @Test
    void generateId_restartWithinTheStep_noStoredIdAgain() {
        SnowflakeIdGenerator before = generator(1, 0);
        List<Long> stored = LongStream.range(0, 5_000).mapToObj(i -> before.generateId()).toList();

        clock -= 1_200;
        SnowflakeIdGenerator after = generator(1, stored.getLast());

        assertTrue(after.generateId() > stored.getLast());
    }

    /** The highest stored id may come from another node: its time counts, not its node. */
    @Test
    void generateId_storedIdOfAnotherNode_goesOnAfterItsTime() {
        long ofNode31 = generator(31, 0).generateId();

        assertEquals(FIRST_ID_AT_NOW + (1L << 22), generator(1, ofNode31).generateId());
    }

    @Test
    void generateId_twoNodesAtTheSameMoment_noIdTwice() {
        assertEquals(FIRST_ID_AT_NOW + (1L << 12), generator(2, 0).generateId());
        assertEquals(FIRST_ID_AT_NOW - (1L << 12), generator(0, 0).generateId());
        assertEquals(FIRST_ID_AT_NOW + (30L << 12), generator(31, 0).generateId());
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 32})
    void create_nodeIdOutOfRange_refused(int nodeId) {
        assertThrows(IllegalArgumentException.class, () -> generator(nodeId, 0));
    }

    @Test
    void generateId_manyThreads_noIdTwice() throws Exception {
        SnowflakeIdGenerator ids = generator(1, 0);
        Set<Long> given = ConcurrentHashMap.newKeySet();
        try (ExecutorService threads = Executors.newFixedThreadPool(8)) {
            List<Future<?>> runs = IntStream.range(0, 8).<Future<?>>mapToObj(thread -> threads.submit(() -> {
                for (int i = 0; i < 10_000; i++) {
                    given.add(ids.generateId());
                }
            })).toList();
            for (Future<?> run : runs) {
                run.get();
            }
        }
        assertEquals(80_000, given.size());
    }
}
