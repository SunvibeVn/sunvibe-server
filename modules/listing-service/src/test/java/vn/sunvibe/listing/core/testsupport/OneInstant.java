package vn.sunvibe.listing.core.testsupport;

import org.junit.jupiter.api.function.Executable;
import vn.sunvibe.shared.time.AppClock;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * One request asks E05 at one instant, its own (brokerage-agreement E05-S12 spec S12-D10): the instants the double kept
 * during one call of a use case are one value, and it is the time of the request.
 */
public final class OneInstant {

    private OneInstant() {
    }

    /**
     * The call of a class that reads the clock itself: its one instant lies between the clock read just before the call,
     * cut to the microsecond as the services do, and the clock read just after it.
     */
    public static void assertOwn(String call, StubAdvertisingRightPort rights, Executable request) {
        Instant before = AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
        Instant asked = askedDuring(call, rights, request);
        Instant after = AppClock.currentUTC();
        assertFalse(asked.isBefore(before), call + ": asked at " + asked + ", begun at " + before);
        assertFalse(asked.isAfter(after), call + ": asked at " + asked + ", over at " + after);
    }

    /** The call of a class that is given its instant: that one, and no other. */
    public static void assertGiven(String call, StubAdvertisingRightPort rights, Instant given, Executable request) {
        assertEquals(given, askedDuring(call, rights, request), call);
    }

    private static Instant askedDuring(String call, StubAdvertisingRightPort rights, Executable request) {
        int earlier = rights.instants().size();
        assertDoesNotThrow(request, call);
        List<Instant> kept = rights.instants();
        Set<Instant> asked = new LinkedHashSet<>(kept.subList(earlier, kept.size()));
        assertEquals(1, asked.size(), call + ": the instants E05 was asked at " + asked);
        return asked.iterator().next();
    }
}
