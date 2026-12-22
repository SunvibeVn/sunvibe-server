package vn.sunvibe.shared.time;

import java.time.Instant;
import java.time.LocalDateTime;

/**
 * The wall clock main code reads the time from. It is static, so a time rule takes the time as a parameter to be
 * testable.
 */
public class AppClock {

    // Get current time type Instant
    public static Instant currentUTC() {
        return Instant.now();
    }

    // Get current time type LocalDateTime (legacy method for backward compatibility)
    public static LocalDateTime currentLocalTime() {
        return LocalDateTime.now();
    }

}
