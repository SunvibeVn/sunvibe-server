package vn.sunvibe.shared.generator.id;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The ids of SV-460 (a clock that is set back), SV-100 (the node id) and SV-501 (a stored id far ahead of the clock). */
class SnowflakeIdGeneratorTest {

    private static final long NOW = Instant.parse("2026-12-26T05:00:00Z").toEpochMilli();
    /** What io.github.kronst snowflake-id-core 1.0.0, the library used before, gave for node 1 at NOW as its first id. */
    private static final long FIRST_ID_AT_NOW = (NOW - 1288834974657L) << 22 | 1L << 17 | 1L << 12;

    private static final long DAY = 86_400_000;

    private long clock = NOW;

    private SnowflakeIdGenerator generator(int nodeId, long highestStoredId) {
        return new SnowflakeIdGenerator(nodeId, highestStoredId, () -> clock);
    }

    private static long idAt(long time) {
        return time - 1288834974657L << 22 | 1L << 17 | 1L << 12;
    }

    @Test
    void generateId_sameMillisecond_countsUp_nextMillisecondStartsAgain() {
        SnowflakeIdGenerator ids = generator(1, 0);

        assertEquals(List.of(FIRST_ID_AT_NOW, FIRST_ID_AT_NOW + 1), List.of(ids.generateId(), ids.generateId()));
        clock++;
        assertEquals(FIRST_ID_AT_NOW + (1L << 22), ids.generateId());
    }

    /** The line the runbook names: once while the clock is behind, and again only when it falls behind anew. */
    @Test
    void generateId_clockBehind_warnsOncePerStep() {
        SnowflakeIdGenerator ids = generator(1, 0);
        ids.generateId();

        assertEquals(1, warnings(() -> {
            clock = NOW - 1_200;
            ids.generateId();
            ids.generateId();
        }));
        assertEquals(1, warnings(() -> {
            clock = NOW + 1;
            ids.generateId();
            clock = NOW - 1_200;
            ids.generateId();
        }));
    }

    /** A thread that stopped between its look at the clock and its id is late, not the clock. */
    @Test
    void generateId_oldLookAtTheClock_noWarning() {
        Iterator<Long> looks = List.of(NOW, NOW - 1_200, NOW).iterator();
        SnowflakeIdGenerator ids = new SnowflakeIdGenerator(1, 0, looks::next);
        ids.generateId();

        assertEquals(0, warnings(ids::generateId));
    }

    private static int warnings(Runnable calls) {
        return (int) lines(calls).stream().filter(line -> line.startsWith("ID_CLOCK_BEHIND")).count();
    }

    private static List<String> lines(Runnable calls) {
        Logger logger = (Logger) LoggerFactory.getLogger(SnowflakeIdGenerator.class);
        ListAppender<ILoggingEvent> lines = new ListAppender<>();
        lines.start();
        logger.addAppender(lines);
        try {
            calls.run();
        } finally {
            logger.detachAppender(lines);
        }
        return lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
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

    /** SV-501: ids go on after such a row, and the log says which tables hold one, never the id. */
    @Test
    void start_storedIdsMoreThanADayAhead_logNamesTheirTables() {
        Map<String, Long> highestIds = Map.of("rows_a", idAt(NOW + DAY + 1), "rows_b", idAt(NOW + 30 * DAY),
                "rows_c", idAt(NOW + DAY), "rows_d", 7L);
        long[] highest = new long[1];

        List<String> lines = lines(() -> highest[0] = SnowflakeIdGenerator.highestStoredId(highestIds, NOW));

        assertEquals(idAt(NOW + 30 * DAY), highest[0]);
        assertEquals(1, lines.size(), "one line: " + lines);
        assertTrue(lines.getFirst().startsWith("ID_STORED_AHEAD"), lines.getFirst());
        assertTrue(lines.getFirst().contains("[rows_a, rows_b]"), lines.getFirst());
        assertFalse(lines.getFirst().matches(".*\\d{5}.*"), "no value of a row: " + lines.getFirst());
    }

    @Test
    void start_storedIdsUpToADayAhead_noLine() {
        assertEquals(List.of(), lines(() -> SnowflakeIdGenerator.highestStoredId(
                Map.of("rows_a", idAt(NOW + DAY), "rows_b", idAt(NOW - DAY)), NOW)));
    }

    /** SV-501: the ids after these would soon be negative numbers, before every other one, so the API does not start. */
    @ParameterizedTest
    @ValueSource(longs = {0, 1, DAY - 1})
    void start_storedIdInTheLastDayOfBigint_refusedWithTheTable(long beforeTheEnd) {
        long id = Long.MAX_VALUE - (beforeTheEnd << 22);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> SnowflakeIdGenerator.highestStoredId(Map.of("rows_a", 7L, "rows_b", id), NOW));

        assertTrue(refused.getMessage().startsWith("ID_STORED_AT_THE_END"), refused.getMessage());
        assertTrue(refused.getMessage().contains("[rows_b]"), refused.getMessage());
        assertFalse(refused.getMessage().matches(".*\\d{5}.*"), "no value of a row: " + refused.getMessage());
    }

    /** The highest id the start takes still has a day of ids after it. */
    @Test
    void start_storedIdADayBeforeTheEndOfBigint_idsGrow() {
        long id = Long.MAX_VALUE - (DAY << 22);
        SnowflakeIdGenerator ids = generator(1, SnowflakeIdGenerator.highestStoredId(Map.of("rows_a", id), NOW));

        assertTrue(ids.generateId() > id);
        assertTrue(generator(1, id + (DAY - 1 << 22)).generateId() > id, "the last millisecond a day later");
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
