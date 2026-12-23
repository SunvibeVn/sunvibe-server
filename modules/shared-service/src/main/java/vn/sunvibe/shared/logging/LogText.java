package vn.sunvibe.shared.logging;

import java.util.regex.Pattern;

/** Makes a value the client chose, such as a request path or a header, safe to write into a log line. */
public final class LogText {

    static final int MAX_LENGTH = 200;

    /** Control, format (text direction) and line separator characters: they could forge or disguise a log line. */
    private static final Pattern UNSAFE = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]");

    private LogText() {}

    /** The first 200 characters, "..." when there were more, and "?" for each unsafe character; null stays null. */
    public static String of(String value) {
        if (value == null) {
            return null;
        }
        boolean cut = value.length() > MAX_LENGTH;
        String shown = UNSAFE.matcher(cut ? value.substring(0, MAX_LENGTH) : value).replaceAll("?");
        return cut ? shown + "..." : shown;
    }
}
