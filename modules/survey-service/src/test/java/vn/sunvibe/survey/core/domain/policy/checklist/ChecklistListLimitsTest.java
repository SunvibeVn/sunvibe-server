package vn.sunvibe.survey.core.domain.policy.checklist;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import vn.sunvibe.survey.core.domain.exception.checklist.ChecklistValidationException;
import vn.sunvibe.survey.core.domain.model.checklist.AmenitiesContent;
import vn.sunvibe.survey.core.domain.model.checklist.AmenitiesSpace;
import vn.sunvibe.survey.core.domain.model.checklist.AmenityCode;
import vn.sunvibe.survey.core.domain.model.checklist.ChecklistSource;
import vn.sunvibe.survey.core.domain.model.checklist.ConditionContent;
import vn.sunvibe.survey.core.domain.model.checklist.DimensionsContent;
import vn.sunvibe.survey.core.domain.model.checklist.EvidenceRejection;
import vn.sunvibe.survey.core.domain.model.checklist.Field;
import vn.sunvibe.survey.core.domain.model.checklist.GroupContent;
import vn.sunvibe.survey.core.domain.model.checklist.IdentificationContent;
import vn.sunvibe.survey.core.domain.model.checklist.PartsContent;
import vn.sunvibe.survey.core.domain.model.checklist.RentalScope;
import vn.sunvibe.survey.core.domain.model.checklist.SafetyContent;
import vn.sunvibe.survey.core.domain.model.checklist.SourcedField;
import vn.sunvibe.survey.core.domain.model.checklist.TermsCommon;
import vn.sunvibe.survey.core.domain.model.checklist.TermsContent;
import vn.sunvibe.survey.core.domain.model.checklist.TermsSpace;
import vn.sunvibe.survey.core.domain.model.checklist.Violation;
import vn.sunvibe.survey.core.domain.policy.media.MediaLimits;
import vn.sunvibe.survey.core.testsupport.ChecklistFixture;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The length of every list of a checklist body is checked before its elements (survey-checklist spec 4.6): one element
 * above the maximum gives the length violation and none of an element. The request records take their
 * {@code @Size} from the same constants, and a body is read up to that one element.
 */
class ChecklistListLimitsTest {

    static Stream<Arguments> lists() {
        return Stream.of(
                list("content.spaces", TemplateV1Rules.MAX_SPACES, n -> new IdentificationContent(null, null, null, null,
                        RentalScope.PARTS, nulls(n), null, null)),
                list("content.spaces", TemplateV1Rules.MAX_SPACES, n -> new PartsContent(null, null, null, nulls(n))),
                list("content.spaces", TemplateV1Rules.MAX_SPACES, n -> new DimensionsContent(nulls(n))),
                list("content.spaces", TemplateV1Rules.MAX_SPACES, n -> new ConditionContent(null, null, nulls(n))),
                list("content.spaces", TemplateV1Rules.MAX_SPACES, n -> new AmenitiesContent(null, nulls(n), null)),
                list("content.spaces", TemplateV1Rules.MAX_SPACES, n -> new TermsContent(null, nulls(n))),
                list("content.hazards.value", TemplateV1Rules.MAX_HAZARDS,
                        n -> new SafetyContent(null, null, Field.value(nulls(n)))),
                list("content.sharedItems", TemplateV1Rules.MAX_AMENITY_ITEMS,
                        n -> new AmenitiesContent(nulls(n), null, null)),
                list("content.spaces.0.items", TemplateV1Rules.MAX_AMENITY_ITEMS, n -> new AmenitiesContent(null,
                        List.of(new AmenitiesSpace(ChecklistFixture.SPACE_1, null, nulls(n))), null)),
                list("content.otherItems", TemplateV1Rules.MAX_OTHER_ITEMS,
                        n -> new AmenitiesContent(null, null, nulls(n))),
                list("content.common.otherFees.value", TemplateV1Rules.MAX_FEES, n -> new TermsContent(
                        new TermsCommon(null, null, null, null, null,
                                SourcedField.of(nulls(n), ChecklistSource.OBSERVED_ON_SITE), null, null, null), null)),
                list("content.spaces.0.spaceFees.value", TemplateV1Rules.MAX_FEES, n -> new TermsContent(null,
                        List.of(new TermsSpace(ChecklistFixture.SPACE_1, null, null, null, null, null,
                                SourcedField.of(nulls(n), ChecklistSource.OBSERVED_ON_SITE))))));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("lists")
    void list_oneAboveTheMaximum_itsLengthOnly(String path, int max, IntFunction<GroupContent> content) {
        assertEquals(List.of(path), under(path, content.apply(max + 1)));
        assertEquals(List.of(path + ".0"), under(path, content.apply(max)), "within the maximum the elements are checked");
    }

    @Test
    void amenityItems_maximumIsOneOfEachCode() {
        assertEquals(AmenityCode.values().length, TemplateV1Rules.MAX_AMENITY_ITEMS);
    }

    /** At most {@code MediaLimits.MAX_SELECTED} photos are frozen and each is marked once, so one mark more is refused. */
    @Test
    void rejectedEvidence_oneMarkAboveTheFrozenPhotos_refused() {
        List<EvidenceRejection> marks = IntStream.rangeClosed(0, MediaLimits.MAX_SELECTED)
                .mapToObj(i -> new EvidenceRejection("photo-" + i, "blurred")).toList();
        Set<String> frozen = marks.stream().limit(MediaLimits.MAX_SELECTED).map(EvidenceRejection::mediaId)
                .collect(Collectors.toSet());

        assertThrows(ChecklistValidationException.class, () -> DecisionPolicy.checkRejections(marks, frozen));
    }

    private static List<String> under(String path, GroupContent content) {
        ChecklistValidationException refused = assertThrows(ChecklistValidationException.class,
                () -> TemplateV1Rules.checkAndNormalise(content, ChecklistFixture.TODAY));
        return refused.violations().stream().map(Violation::path)
                .filter(field -> field.equals(path) || field.startsWith(path + ".")).toList();
    }

    private static Arguments list(String path, int max, IntFunction<GroupContent> content) {
        return arguments(path, max, content);
    }

    private static <T> List<T> nulls(int count) {
        return Collections.nCopies(count, null);
    }
}
