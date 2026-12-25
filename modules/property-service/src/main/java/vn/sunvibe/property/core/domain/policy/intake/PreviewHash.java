package vn.sunvibe.property.core.domain.policy.intake;

import vn.sunvibe.property.core.domain.model.intake.ScopeHash;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The hash a completion must name (property-create intake spec 7.1, US-6 AC-1): a change to the source, selection, target,
 * a property or unit version, availability, assignee or proof makes an old preview stale.
 */
public final class PreviewHash {

    private static final String SEPARATOR = "\u001F";

    private PreviewHash() {
    }

    /**
     * @param selection    the selected space ids
     * @param mappings     space id to unit id, on a link
     * @param versions     property and unit versions the preview read
     * @param availability one stable line per availability item
     * @param checkedAtOrNull when the contact of the landlord behind evidence on paper was verified, so that a recheck makes an
     *                        old preview stale (property-create paper-owner spec 4.11); null for an account
     */
    public record Inputs(String sourceSha, List<String> selection, String targetMode, String propertyIdOrNull,
                         String canonicalSpaceIdOrNull, Map<String, String> mappings, Map<String, Long> versions,
                         List<String> availability, String assignee, String proofId, Instant checkedAtOrNull) {

        /** The inputs of an account's preview. */
        public Inputs(String sourceSha, List<String> selection, String targetMode, String propertyIdOrNull,
                      String canonicalSpaceIdOrNull, Map<String, String> mappings, Map<String, Long> versions,
                      List<String> availability, String assignee, String proofId) {
            this(sourceSha, selection, targetMode, propertyIdOrNull, canonicalSpaceIdOrNull, mappings, versions, availability,
                    assignee, proofId, null);
        }

        @Override
        public String toString() {
            return "PreviewHash.Inputs[hidden]";
        }
    }

    public static String of(Inputs inputs) {
        String text = String.join(SEPARATOR, inputs.sourceSha(), sorted(inputs.selection()),
                String.valueOf(inputs.targetMode()), String.valueOf(inputs.propertyIdOrNull()),
                String.valueOf(inputs.canonicalSpaceIdOrNull()), new TreeMap<>(inputs.mappings()).toString(),
                new TreeMap<>(inputs.versions()).toString(), sorted(inputs.availability()), inputs.assignee(),
                inputs.proofId());
        return ScopeHash.sha256(inputs.checkedAtOrNull() == null ? text : text + SEPARATOR + inputs.checkedAtOrNull());
    }

    private static String sorted(List<String> values) {
        return String.join(",", values.stream().sorted().toList());
    }
}
