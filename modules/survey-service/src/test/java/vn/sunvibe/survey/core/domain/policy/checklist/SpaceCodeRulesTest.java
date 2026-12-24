package vn.sunvibe.survey.core.domain.policy.checklist;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.survey.core.domain.exception.checklist.ChecklistValidationException;
import vn.sunvibe.survey.core.domain.model.checklist.IdentificationContent;
import vn.sunvibe.survey.core.domain.model.checklist.ObservedSpace;
import vn.sunvibe.survey.core.domain.model.checklist.RentalScope;
import vn.sunvibe.survey.core.domain.model.checklist.Violation;

import java.io.IOException;
import java.io.InputStream;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static vn.sunvibe.survey.core.testsupport.ChecklistFixture.SPACE_1;
import static vn.sunvibe.survey.core.testsupport.ChecklistFixture.SPACE_2;
import static vn.sunvibe.survey.core.testsupport.ChecklistFixture.TODAY;
import static vn.sunvibe.survey.core.testsupport.ChecklistFixture.identification;
import static vn.sunvibe.survey.core.testsupport.ChecklistFixture.observedSpace;

/**
 * SV-445: when two space codes are one, and what a code needs. The cases are {@code checklist/space-codes.json}, a
 * table written for the web app's test too: a change of it is a change of both.
 */
class SpaceCodeRulesTest {

    private static final JsonNode TABLE = table();
    private static final Map<String, String> MESSAGES = Map.of(
            "phone", " looks like it holds a phone number, which must not be stored: write another code.",
            "noLetterOrDigit", " must hold at least one letter or digit.");
    /** The vowels a tone mark can stand on, and the five tone marks. */
    private static final String VOWELS = "aăâeêioôơuưy";
    private static final String TONES = "\u0300\u0301\u0303\u0309\u0323";

    @Test
    void pairs_ofTheTable_areOneCodeOrTwo() {
        List<Executable> checks = new ArrayList<>();
        for (JsonNode pair : TABLE.path("pairs")) {
            String first = pair.path("first").asString();
            String second = pair.path("second").asString();
            boolean same = pair.path("same").asBoolean();
            checks.add(() -> assertSame(same, first, second));
            checks.add(() -> assertSame(same, second, first));
        }
        assertFalse(checks.isEmpty());
        assertAll(checks);
    }

    @Test
    void codes_ofTheTable_areAcceptedOrRefusedForTheirReason() {
        List<Executable> checks = new ArrayList<>();
        for (JsonNode row : TABLE.path("codes")) {
            String code = row.path("code").asString();
            List<String> expected = row.path("problem").isNull() ? List.of()
                    : List.of("content.spaces.0.code" + MESSAGES.get(row.path("problem").asString()));
            checks.add(() -> assertEquals(expected, messages(RentalScope.WHOLE, code), code));
        }
        assertFalse(checks.isEmpty());
        assertAll(checks);
    }

    /** The key only compares: a code keeps its case, its inner spaces and the place of its tone mark. */
    @Test
    void acceptedCode_isStoredAsTyped() {
        for (String code : List.of("TOÀ A", "Tòa A", "P  101", "Qúy 3")) {
            assertEquals(code, checked(RentalScope.WHOLE, code).get(0).code());
        }
    }

    /** Both ways to place a tone mark, for every two vowels in a row and every tone. */
    @Test
    void toneMark_onEitherOfTwoVowels_isOneCode() {
        List<Executable> checks = new ArrayList<>();
        for (String first : VOWELS.split("")) {
            for (String second : VOWELS.split("")) {
                for (String tone : TONES.split("")) {
                    String onFirst = "H" + first + tone + second + " 1";
                    String onSecond = "H" + first + second + tone + " 1";
                    checks.add(() -> assertSame(true, onFirst, onSecond));
                    checks.add(() -> assertSame(false, "H" + first + second + " 1", onSecond));
                }
            }
        }
        assertAll(checks);
    }

    /** Nothing but the case joins two letters: a tone, a hat, a horn and the bar of đ all make another code. */
    @Test
    void singleLetters_thatDifferInMoreThanCase_areTwoCodes() {
        List<String> letters = new ArrayList<>(List.of("bcdfghjklmnpqrstvwxzđ".split("")));
        for (String vowel : VOWELS.split("")) {
            letters.add(vowel);
            for (String tone : TONES.split("")) {
                letters.add(Normalizer.normalize(vowel + tone, Normalizer.Form.NFC));
            }
        }
        assertEquals(21 + 72, letters.size());
        List<Executable> checks = new ArrayList<>();
        for (int i = 0; i < letters.size(); i++) {
            for (int j = 0; j < letters.size(); j++) {
                boolean same = i == j;
                String lower = letters.get(i);
                String upper = letters.get(j).toUpperCase(Locale.ROOT);
                checks.add(() -> assertSame(same, lower, upper));
            }
        }
        assertAll(checks);
    }

    /** The second of two equal codes is the one refused, at its own field. */
    private static void assertSame(boolean same, String first, String second) {
        assertEquals(same ? List.of("content.spaces.1.code is already used by another space.") : List.of(),
                messages(RentalScope.PARTS, first, second), () -> first + " | " + second);
    }

    private static List<String> messages(RentalScope scope, String... codes) {
        try {
            checked(scope, codes);
            return List.of();
        } catch (ChecklistValidationException refused) {
            return refused.violations().stream().map(Violation::message).toList();
        }
    }

    private static List<ObservedSpace> checked(RentalScope scope, String... codes) {
        List<ObservedSpace> spaces = new ArrayList<>();
        for (String code : codes) {
            spaces.add(observedSpace(spaces.isEmpty() ? SPACE_1 : SPACE_2, code));
        }
        return ((IdentificationContent) TemplateV1Rules.checkAndNormalise(identification(scope, spaces), TODAY))
                .spaces();
    }

    private static JsonNode table() {
        try (InputStream file = SpaceCodeRulesTest.class.getResourceAsStream("/checklist/space-codes.json")) {
            return JsonMapper.builder().build().readTree(file);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
