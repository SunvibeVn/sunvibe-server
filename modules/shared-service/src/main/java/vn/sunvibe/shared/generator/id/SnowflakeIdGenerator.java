package vn.sunvibe.shared.generator.id;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Ids that grow with time (ADR-006): 41 bits of milliseconds since {@link #EPOCH}, 5 of the data centre, always 1, 5 of
 * the node and 12 of a counter.
 *
 * <p>Each id is larger than the one before, whatever the clock does: when it is set back, the ids go on from the last
 * time used until the clock has passed it (SV-460). A new process goes on after the highest id the database holds, so a
 * restart while the clock is behind gives no stored id again. What it cannot know is an id that another process with the
 * same node id stores after that read: two instances that run at once must have different node ids (SV-100), and nothing
 * here or in the database is sure to notice when they do not.
 */
@Slf4j
@Component
@Qualifier("Snowflake")
public class SnowflakeIdGenerator implements IdGenerator<Long> {

    /** 2010-11-04T01:42:54.657Z. Every stored id counts from it. */
    private static final long EPOCH = 1_288_834_974_657L;
    private static final int COUNTER_BITS = 12;
    private static final int NODE_SHIFT = COUNTER_BITS;
    private static final int DATA_CENTRE_SHIFT = NODE_SHIFT + 5;
    private static final int TIME_SHIFT = DATA_CENTRE_SHIFT + 5;
    private static final long COUNTER_MASK = (1L << COUNTER_BITS) - 1;
    private static final int LARGEST_NODE_ID = 31;
    private static final long DATA_CENTRE_ID = 1;
    private static final long WORTH_A_WARNING_MS = 100;
    /** The 41 bits full: a time after it would set the sign bit. */
    private static final long LARGEST_TIME = Long.MAX_VALUE >> TIME_SHIFT;
    private static final long ONE_DAY_MS = 86_400_000;
    private static final String RUNBOOK = "scripts/ops/README.md, \"An id far ahead of the clock\"";

    private final long origin;
    private final LongSupplier clock;
    /** The time and the counter of the last id, the counter in the lower bits: one more is always the next id. */
    private final AtomicLong lastUsed;
    private final AtomicBoolean aheadOfClock = new AtomicBoolean();

    /** Spring Boot makes every {@code JdbcTemplate} wait for Flyway, so the tables are there to be read. */
    @Autowired
    public SnowflakeIdGenerator(@Value("${app.id-generator.node-id:1}") int nodeId, JdbcTemplate jdbcTemplate) {
        this(nodeId, highestStoredId(highestIds(jdbcTemplate), System.currentTimeMillis()), System::currentTimeMillis);
    }

    SnowflakeIdGenerator(int nodeId, long highestStoredId, LongSupplier clock) {
        if (nodeId < 0 || nodeId > LARGEST_NODE_ID) {
            throw new IllegalArgumentException("app.id-generator.node-id is 0 to " + LARGEST_NODE_ID + ".");
        }
        this.origin = DATA_CENTRE_ID << DATA_CENTRE_SHIFT | (long) nodeId << NODE_SHIFT;
        this.clock = clock;
        // The whole millisecond of the stored id counts as used: its counter may belong to another node
        this.lastUsed = new AtomicLong(highestStoredId >> TIME_SHIFT << COUNTER_BITS | COUNTER_MASK);
    }

    @Override
    public Long generateId() {
        long now = clock.getAsLong() - EPOCH;
        long used = lastUsed.updateAndGet(last -> Math.max(last + 1, now << COUNTER_BITS));
        long time = used >> COUNTER_BITS;
        warnOnce(time, now);
        return time << TIME_SHIFT | origin | used & COUNTER_MASK;
    }

    private void warnOnce(long time, long now) {
        if (time - now < WORTH_A_WARNING_MS) {
            if (aheadOfClock.get()) {
                aheadOfClock.set(false);
            }
            return;
        }
        // The thread may have stopped after its first look, while others drew ids: only a second look tells
        long aheadMs = time - (clock.getAsLong() - EPOCH);
        if (aheadMs >= WORTH_A_WARNING_MS && aheadOfClock.compareAndSet(false, true)) {
            log.warn("ID_CLOCK_BEHIND the clock is {} ms behind the last id; ids go on from there", aheadMs);
        }
    }

    /**
     * The id to go on after, from the highest one of each table (SV-501). One in the last day of what a {@code BIGINT}
     * holds stops the start: ids that go on from it could become negative numbers, before every other one. One more than a
     * day ahead of the clock is taken, and the log says so. Both name the tables and never a value of a row.
     */
    static long highestStoredId(Map<String, Long> highestIds, long clock) {
        List<String> atTheEnd = tablesAfter(highestIds, LARGEST_TIME - ONE_DAY_MS);
        if (!atTheEnd.isEmpty()) {
            throw new IllegalStateException("ID_STORED_AT_THE_END the highest id of " + atTheEnd + " is too near the end of"
                    + " BIGINT: new ids could become negative. Correct the row first, see " + RUNBOOK);
        }
        List<String> ahead = tablesAfter(highestIds, clock - EPOCH + ONE_DAY_MS);
        if (!ahead.isEmpty()) {
            log.warn("ID_STORED_AHEAD the highest id of {} is more than a day ahead of the clock; new ids of every table go"
                    + " on from the highest one. See {}", ahead, RUNBOOK);
        }
        return highestIds.values().stream().mapToLong(Long::longValue).max().orElse(0);
    }

    private static List<String> tablesAfter(Map<String, Long> highestIds, long time) {
        return highestIds.entrySet().stream().filter(highest -> highest.getValue() >> TIME_SHIFT > time)
                .map(Map.Entry::getKey).sorted().toList();
    }

    /**
     * The highest value of every {@code BIGINT} column {@code id}, by table; a table without a row is left out. They are
     * Snowflakes, and smaller numbers the database counts.
     */
    private static Map<String, Long> highestIds(JdbcTemplate jdbcTemplate) {
        Map<String, Long> highestIds = new HashMap<>();
        for (String table : jdbcTemplate.queryForList("""
                select t.table_name from information_schema.tables t
                join information_schema.columns c
                  on c.table_schema = t.table_schema and c.table_name = t.table_name
                where t.table_schema = current_schema and t.table_type = 'BASE TABLE'
                  and lower(c.column_name) = 'id' and lower(c.data_type) = 'bigint'
                """, String.class)) {
            Long highest = jdbcTemplate.queryForObject("select max(id) from \"" + table + "\"", Long.class);
            if (highest != null) {
                highestIds.put(table, highest);
            }
        }
        return highestIds;
    }
}
