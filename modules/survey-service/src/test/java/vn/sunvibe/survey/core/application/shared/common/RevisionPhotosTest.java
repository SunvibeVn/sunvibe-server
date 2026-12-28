package vn.sunvibe.survey.core.application.shared.common;

import org.junit.jupiter.api.Test;
import vn.sunvibe.survey.core.domain.model.media.EvidenceCategory;
import vn.sunvibe.survey.core.domain.model.media.MediaPlacement;
import vn.sunvibe.survey.core.domain.model.media.MediaSelection;
import vn.sunvibe.survey.core.domain.model.media.RemovalKind;
import vn.sunvibe.survey.core.domain.model.media.SurveyMedia;
import vn.sunvibe.survey.core.testsupport.InMemoryMediaRepositories;
import vn.sunvibe.survey.core.testsupport.InMemoryReviewRepositories;
import vn.sunvibe.survey.core.testsupport.MediaFixture;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The photos of several revisions at once are those of each alone, in its order (survey-checklist submission spec 4.6). */
class RevisionPhotosTest {

    private static final String FIRST = "01JCHECK000000000000000001";
    private static final String SECOND = "01JCHECK000000000000000002";
    private static final String THIRD = "01JCHECK000000000000000003";
    private static final String EMPTY = "01JCHECK000000000000000004";
    private static final String SALE = "01JSA1E0000000000000000001";

    private final List<String> journal = new ArrayList<>();
    private final InMemoryMediaRepositories.Media media = new InMemoryMediaRepositories.Media(journal);
    private final InMemoryReviewRepositories.Selections selections = new InMemoryReviewRepositories.Selections(journal);
    private final RevisionPhotos photos = new RevisionPhotos(media, selections);

    private SurveyMedia photo(String checklistId, int number) {
        SurveyMedia photo = SurveyMedia.create(MediaFixture.newId(), checklistId,
                String.format("%sK%09d", checklistId.substring(10), number), number, MediaPlacement.asset(),
                EvidenceCategory.EXTERIOR_ACCESS, null, SALE, 1000L, MediaFixture.sha(number), MediaFixture.T0);
        media.put(photo);
        return photo;
    }

    private static MediaSelection carried(String checklistId, SurveyMedia photo) {
        return MediaSelection.carried(checklistId, photo.getId(), FIRST, MediaFixture.T0);
    }

    private static List<String> ids(List<SurveyMedia> photos) {
        return photos.stream().map(photo -> photo.getId().getValue()).toList();
    }

    @Test
    void ofEach_ownCarriedSharedAndDeselected_eachAsAlone() {
        SurveyMedia shared = photo(FIRST, 1);
        SurveyMedia left = photo(FIRST, 2);
        SurveyMedia later = photo(SECOND, 2);
        SurveyMedia earlier = photo(SECOND, 1);
        selections.insertAll(List.of(carried(SECOND, left), carried(SECOND, shared), carried(THIRD, shared),
                carried(THIRD, left).deselected(SALE, RemovalKind.HOLDER, null, null, MediaFixture.T0)));

        Map<String, List<SurveyMedia>> each = photos.ofEach(List.of(THIRD, EMPTY, SECOND, FIRST));

        assertEquals(ids(List.of(shared, left)), ids(each.get(FIRST)));
        assertEquals(ids(List.of(earlier, later, shared, left)), ids(each.get(SECOND)), "own by number, then carried by id");
        assertEquals(ids(List.of(shared)), ids(each.get(THIRD)));
        assertEquals(List.of(), each.get(EMPTY));
        for (String revision : List.of(FIRST, SECOND, THIRD, EMPTY)) {
            assertEquals(ids(photos.of(revision)), ids(each.get(revision)), revision);
        }
    }

    @Test
    void ofEach_noRevision_empty() {
        assertEquals(Map.of(), photos.ofEach(List.of()));
    }
}
