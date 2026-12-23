package vn.sunvibe.listing.core.application.shared;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.exception.PhotoRateLimitedException;
import vn.sunvibe.listing.core.application.exception.PhotoServerBusyException;
import vn.sunvibe.listing.core.application.shared.PhotoReadSlots.Slot;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The images one user and one instance read at a time (ADR-011 decision 2; listing-publish E06-S13 spec 3.8, 5.6): 6 and
 * 32, refused at once and never waited for, each place given back once.
 */
class PhotoReadSlotsTest {

    private static final String USER = "01USER";

    private final PhotoReadSlots slots = new PhotoReadSlots();

    @Test
    void take_seventhOfOneUser_rateLimited() {
        List<Slot> reading = take(USER, 6);

        PhotoRateLimitedException refused = assertThrows(PhotoRateLimitedException.class, () -> slots.take(USER));

        assertEquals("concurrency", refused.getField());
        assertEquals(2, refused.getRetryAfterSeconds());
        take("01OTHER", 6);

        reading.getFirst().close();
        slots.take(USER);
        assertThrows(PhotoRateLimitedException.class, () -> slots.take(USER));
    }

    @Test
    void take_thirtyThirdOfInstance_serverBusy() {
        List<Slot> reading = fillTheInstance();

        assertThrows(PhotoServerBusyException.class, () -> slots.take("01LATE"));

        reading.getFirst().close();
        slots.take("01LATE");
        assertThrows(PhotoServerBusyException.class, () -> slots.take("01LATE"));
    }

    @Test
    void close_twice_oneSlotBack() {
        List<Slot> reading = fillTheInstance();
        reading.getFirst().close();
        reading.getFirst().close();

        // user 0 had its six: one place of its own and one of the instance are free, not two
        slots.take("01READER0");
        assertThrows(PhotoRateLimitedException.class, () -> slots.take("01READER0"));
        assertThrows(PhotoServerBusyException.class, () -> slots.take("01LATE"));
    }

    /** Neither refusal keeps a place: not the user's when the instance is full, not the instance's when the user is. */
    @Test
    void take_refused_nothingHeld() {
        List<Slot> reading = fillTheInstance();
        for (int time = 0; time < 10; time++) {
            assertThrows(PhotoServerBusyException.class, () -> slots.take("01LATE"));
        }
        reading.forEach(Slot::close);

        take("01LATE", 6);
        for (int time = 0; time < 40; time++) {
            assertThrows(PhotoRateLimitedException.class, () -> slots.take("01LATE"));
        }
        for (int reader = 0; reader < 26; reader++) {
            slots.take("01NEXT" + reader);
        }
        assertThrows(PhotoServerBusyException.class, () -> slots.take("01LAST"));
    }

    /** All 32 places: six readers with five places each and a sixth for the first two. */
    private List<Slot> fillTheInstance() {
        List<Slot> reading = new ArrayList<>();
        for (int reader = 0; reader < 6; reader++) {
            reading.addAll(take("01READER" + reader, reader < 2 ? 6 : 5));
        }
        assertEquals(32, reading.size());
        return reading;
    }

    private List<Slot> take(String userId, int count) {
        List<Slot> taken = new ArrayList<>();
        for (int number = 0; number < count; number++) {
            taken.add(slots.take(userId));
        }
        return taken;
    }
}
