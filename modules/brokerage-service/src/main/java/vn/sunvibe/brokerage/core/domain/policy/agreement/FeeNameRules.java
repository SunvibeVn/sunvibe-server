package vn.sunvibe.brokerage.core.domain.policy.agreement;

import vn.sunvibe.brokerage.core.domain.model.agreement.MandatoryFee;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * The names a mandatory fee may not keep when a version is locked for signing or activated (brokerage-agreement BR-8,
 * E-16; E05-S9b spec S9b-D11): the English names the survey prefill once proposed, since the paper and the public listing
 * show the fee names in Vietnamese. "Internet" is the same word in both languages, so it is no refused name.
 */
public final class FeeNameRules {

    private static final Set<String> OLD_ENGLISH_NAMES = Set.of("electricity", "water", "parking", "service fee");

    private FeeNameRules() {
    }

    /**
     * The 0-based positions, ascending, of the fees that hold an old English prefill name, whatever its case and spaces;
     * empty for no list. A longer name that only contains one of the words passes.
     */
    public static List<Integer> refusedPositions(List<MandatoryFee> feesOrNull) {
        if (feesOrNull == null) {
            return List.of();
        }
        return IntStream.range(0, feesOrNull.size())
                .filter(position -> OLD_ENGLISH_NAMES.contains(reduced(feesOrNull.get(position).name())))
                .boxed().toList();
    }

    /**
     * The form a name is compared in: each run of white space, no-break spaces included, as one space, the ends stripped,
     * in lower case. The runs go first, because strip() alone keeps a no-break space at an end.
     */
    private static String reduced(String name) {
        StringBuilder collapsed = new StringBuilder();
        boolean inSpace = false;
        for (int codePoint : name.codePoints().toArray()) {
            boolean space = Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint);
            if (!space) {
                collapsed.appendCodePoint(codePoint);
            } else if (!inSpace) {
                collapsed.append(' ');
            }
            inSpace = space;
        }
        return collapsed.toString().strip().toLowerCase(Locale.ROOT);
    }
}
