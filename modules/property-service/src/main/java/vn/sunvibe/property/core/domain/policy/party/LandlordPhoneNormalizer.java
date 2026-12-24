package vn.sunvibe.property.core.domain.policy.party;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The one stored form of a landlord's phone: {@code +84} and 9 digits (property-create paper-owner spec PA-2). It takes the
 * forms acquisition-service takes for a lead's phone, because the two are compared; a test in app holds them equal.
 */
public final class LandlordPhoneNormalizer {

    private static final Pattern SEPARATORS = Pattern.compile("[\\s.\\-()]");
    private static final Pattern FORMAT = Pattern.compile("(?:0|\\+84)([1-9][0-9]{8})");

    private LandlordPhoneNormalizer() {
    }

    /** Empty when it is no such number. */
    public static Optional<String> normalize(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        var number = FORMAT.matcher(SEPARATORS.matcher(raw).replaceAll(""));
        return number.matches() ? Optional.of("+84" + number.group(1)) : Optional.empty();
    }
}
