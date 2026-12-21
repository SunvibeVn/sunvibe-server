package vn.sunvibe.survey.core.application.service.media;

import org.junit.jupiter.api.Test;
import vn.sunvibe.survey.core.domain.repository.media.SurveyPhotoContentRepository;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Whether a hash is a survey photo's (listing-publish E06-S12 spec 5.7): the repository's answer for a well-formed hash,
 * and no read for anything else.
 */
class SurveyPhotoContentServiceTest {

    private static final String KNOWN = "0123456789abcdef".repeat(4);
    private static final String UNKNOWN = "f".repeat(64);

    private final List<String> asked = new ArrayList<>();
    private final SurveyPhotoContentRepository repository = sha256 -> {
        asked.add(sha256);
        return KNOWN.equals(sha256);
    };
    private final SurveyPhotoContentService service = new SurveyPhotoContentService(repository);

    @Test
    void existsWithContent_wellFormedHash_repositoryAnswer() {
        assertTrue(service.existsWithContent(KNOWN));
        assertFalse(service.existsWithContent(UNKNOWN));

        assertEquals(List.of(KNOWN, UNKNOWN), asked);
    }

    @Test
    void existsWithContent_malformedHash_refusedBeforeTheRead() {
        List<String> malformed = new ArrayList<>(List.of("", "a".repeat(63), "a".repeat(65), "A".repeat(64),
                "a".repeat(63) + " ", "g".repeat(64), "a".repeat(64) + "\n"));
        malformed.add(null);

        for (String sha256 : malformed) {
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                    () -> service.existsWithContent(sha256), () -> "taken: " + sha256);
            assertEquals("A SHA-256 is 64 lower-case hex characters.", refused.getMessage());
        }
        assertEquals(List.of(), asked);
    }
}
