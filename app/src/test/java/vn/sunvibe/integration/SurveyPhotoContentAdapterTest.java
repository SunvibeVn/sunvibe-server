package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * The adapter only forwards listing's question about a file's hash to survey's published yes or no (ADR-009; ADR-013
 * decision 1; listing-publish E06-S12 spec 5.7).
 */
class SurveyPhotoContentAdapterTest {

	private static final String SURVEY_PHOTO = "a".repeat(64);
	private static final String OTHER_FILE = "b".repeat(64);

	@Test
	void isSurveyPhoto_hash_providerAnswer() {
		List<String> asked = new ArrayList<>();
		SurveyPhotoContentAdapter adapter = new SurveyPhotoContentAdapter(sha256 -> {
			asked.add(sha256);
			return SURVEY_PHOTO.equals(sha256);
		});

		assertTrue(adapter.isSurveyPhoto(SURVEY_PHOTO));
		assertFalse(adapter.isSurveyPhoto(OTHER_FILE));

		assertEquals(List.of(SURVEY_PHOTO, OTHER_FILE), asked);
	}
}
