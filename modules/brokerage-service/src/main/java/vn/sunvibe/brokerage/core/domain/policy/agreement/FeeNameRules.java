package vn.sunvibe.brokerage.core.domain.policy.agreement;

import vn.sunvibe.brokerage.core.domain.model.agreement.MandatoryFee;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The fee names a version may not be locked or activated with (brokerage-agreement BR-8, E-16, D9-20; E05-S9a spec
 * S9a-D11 (b)): the old English prefill names "Electricity", "Water", "Parking" and "Service fee", in any case and
 * spacing. "Internet" stays allowed. A name is compared after three steps, in this order: each run of characters that are
 * {@link Character#isWhitespace} or {@link Character#isSpaceChar} (so the no-break spaces U+00A0, U+2007 and U+202F too)
 * becomes one U+0020 space; {@link String#strip()} removes the space left at either end; then
 * {@code toLowerCase(Locale.ROOT)}. Collapsing first lets a leading or trailing no-break space be trimmed, which
 * {@code strip()} alone keeps.
 */
public final class FeeNameRules {

    private static final Set<String> OLD_ENGLISH_NAMES = Set.of("electricity", "water", "parking", "service fee");

    private FeeNameRules() {
    }

    /**
     * The 0-based positions of the fees named with an old English prefill name, in list order; empty when none is, and
     * for a null list or a null fee (not a stored state: a fee always has a name).
     */
    public static List<Integer> refusedPositions(List<MandatoryFee> fees) {
        List<Integer> refused = new ArrayList<>();
        if (fees == null) {
            return refused;
        }
        for (int i = 0; i < fees.size(); i++) {
            MandatoryFee fee = fees.get(i);
            if (fee != null && fee.name() != null && OLD_ENGLISH_NAMES.contains(comparable(fee.name()))) {
                refused.add(i);
            }
        }
        return refused;
    }

    private static String comparable(String name) {
        StringBuilder collapsed = new StringBuilder(name.length());
        boolean inSpace = false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                if (!inSpace) {
                    collapsed.append(' ');
                    inSpace = true;
                }
            } else {
                collapsed.append(c);
                inSpace = false;
            }
        }
        return collapsed.toString().strip().toLowerCase(Locale.ROOT);
    }
}
