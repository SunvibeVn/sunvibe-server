package vn.sunvibe.listing.core.domain.model.listing;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The URL words of a listing (listing-detail BR-7; E07-S1 spec E07S1-D3): the Vietnamese name of its type (D-47),
 * "{n} phòng ngủ" when a bedroom count is recorded, and "{Phường | Xã | Đặc khu} {ward name}" when a ward is given,
 * folded to lower-case ASCII letters and digits joined by single dashes. A recorded 0 bedrooms is a value (E07S1-D4).
 * Built only from these codes, the count and the catalog's ward name, never from the title or any free text of a
 * listing; an unknown type or ward kind is refused, so a wrong value fails closed instead of reaching an address.
 */
public record ListingUrlWords(String value) {

    /** Lower-case ASCII words of letters and digits joined by single dashes, or empty (E07-S1 spec A-5). */
    public static final String PATTERN = "^([a-z0-9]+(-[a-z0-9]+)*)?$";

    private static final Pattern FORM = Pattern.compile(PATTERN);
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern NOT_WORD = Pattern.compile("[^a-z0-9]+");
    private static final Pattern EDGE_DASH = Pattern.compile("^-|-$");

    /** The D-47 names of the property types. */
    private static final Map<String, String> TYPE_NAMES = Map.of(
            "HOUSE", "Nhà nguyên căn",
            "WHOLE_BUILDING", "Tòa nhà / tòa căn hộ",
            "VILLA", "Villa",
            "HOMESTAY", "Homestay",
            "CONDOTEL", "Condotel (căn hộ khách sạn)",
            "APARTMENT", "Căn hộ chung cư");

    /** The word of each ward kind of the catalog. */
    private static final Map<String, String> WARD_KIND_WORDS = Map.of(
            "WARD", "Phường",
            "COMMUNE", "Xã",
            "SPECIAL_ZONE", "Đặc khu");

    public ListingUrlWords {
        if (value == null || !FORM.matcher(value).matches()) {
            throw new IllegalArgumentException("URL words are lower-case ASCII words joined by single dashes");
        }
    }

    /**
     * The words of a listing from its type code, its bedroom count and its ward's kind and name, each skipped when
     * absent. The ward kind and name are both given or both absent.
     */
    public static ListingUrlWords of(String propertyTypeOrNull, Integer bedroomsOrNull, String wardTypeOrNull,
                                     String wardNameOrNull) {
        if ((wardTypeOrNull == null) != (wardNameOrNull == null)) {
            throw new IllegalArgumentException("a ward's kind and name are given together");
        }
        List<String> parts = new ArrayList<>(3);
        if (propertyTypeOrNull != null) {
            parts.add(known(TYPE_NAMES, propertyTypeOrNull, "unknown property type"));
        }
        if (bedroomsOrNull != null) {
            if (bedroomsOrNull < 0) {
                throw new IllegalArgumentException("a bedroom count is not negative");
            }
            parts.add(bedroomsOrNull + " phòng ngủ");
        }
        if (wardTypeOrNull != null) {
            parts.add(known(WARD_KIND_WORDS, wardTypeOrNull, "unknown ward kind") + " " + wardNameOrNull);
        }
        return new ListingUrlWords(fold(String.join(" ", parts)));
    }

    private static String known(Map<String, String> names, String code, String failure) {
        String name = names.get(code);
        if (name == null) {
            throw new IllegalArgumentException(failure);
        }
        return name;
    }

    /** đ to d, accents removed, lower case, every other run to one dash, no dash at either end. */
    private static String fold(String text) {
        String withoutD = text.replace('đ', 'd').replace('Đ', 'D');
        String withoutMarks = MARKS.matcher(Normalizer.normalize(withoutD, Normalizer.Form.NFD)).replaceAll("");
        String dashed = NOT_WORD.matcher(withoutMarks.toLowerCase(Locale.ROOT)).replaceAll("-");
        return EDGE_DASH.matcher(dashed).replaceAll("");
    }
}
