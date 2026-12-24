package vn.sunvibe.auth.core.domain.model.auth;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * What a notice of new work says beside its kind (acquisition-owner-lead-queue-ui DS-D10): how many leads, and the request
 * codes of the first ten. Nothing but codes of the exact form gets in, so no text of a person reaches a mail (DS-25). The
 * codes stay out of {@link #toString()}, so out of a log.
 */
public record StaffNoticeDetail(int count, List<String> codes) {

    private static final int MAX_CODES = 10;
    /** The form of an owner lead's request code: no 0, 1, I or O. */
    private static final Pattern REQUEST_CODE = Pattern.compile("SV-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}");

    public StaffNoticeDetail {
        codes = List.copyOf(codes);
        if (count < 1 || codes.size() != Math.min(count, MAX_CODES)
                || !codes.stream().allMatch(StaffNoticeDetail::isRequestCode)) {
            throw new IllegalArgumentException("Not the detail of a staff notice");
        }
    }

    /** The detail of a notice about these leads, at least one. */
    public static StaffNoticeDetail of(List<String> allCodes) {
        return new StaffNoticeDetail(allCodes.size(), allCodes.stream().limit(MAX_CODES).toList());
    }

    public static boolean isRequestCode(String value) {
        return value != null && REQUEST_CODE.matcher(value).matches();
    }

    /** The stored form: the number, then the codes, with a space between. At most 200 characters. */
    public String text() {
        return count + " " + String.join(" ", codes);
    }

    /** Reads {@link #text()} back; empty for anything else, null too. */
    public static Optional<StaffNoticeDetail> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String[] parts = text.split(" ", -1);
        try {
            StaffNoticeDetail detail = new StaffNoticeDetail(Integer.parseInt(parts[0]),
                    Arrays.asList(parts).subList(1, parts.length));
            return Optional.of(detail);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    @Override
    public String toString() {
        return "StaffNoticeDetail[count=" + count + "]";
    }
}
