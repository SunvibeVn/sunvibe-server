package vn.sunvibe.architecture;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

import vn.sunvibe.listing.core.application.command.PhotoCreateCommand;
import vn.sunvibe.listing.core.application.query.ListingPhotoView;
import vn.sunvibe.listing.core.application.query.ListingPublicPhotoView;
import vn.sunvibe.listing.core.application.query.ListingPublicPreviewView;
import vn.sunvibe.listing.core.domain.model.photo.DraftPhotos;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.model.photo.ShownPhoto;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository.PublicPhotoRow;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository.ReadyPhoto;
import vn.sunvibe.listing.core.presentation.dto.request.ListingPhotoCreateRequest;
import vn.sunvibe.listing.core.presentation.dto.response.ListingPhotoItemResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingPublicPreviewPhotoResponse;

/**
 * A photo's caption never reaches a log through the text of a record that carries it (listing-publish E06-S11
 * S11-AC-7; SV-388 item 4): the records of listing-service with a caption are found by their components, and each has a
 * text of its own that leaves the caption out. A new one makes the test red until it is listed here.
 */
class ListingCaptionTextTest {

	private static final String CAPTION = "Phòng ngủ nhìn ra vườn";
	private static final String ID = "01PHOTO0000000000000000001";
	private static final LocalDate DAY = LocalDate.of(2026, 12, 21);
	private static final Instant AT = Instant.parse("2026-12-22T03:00:00Z");

	/** One of each record of the module that has a caption, holding {@link #CAPTION}. */
	private static final List<Record> WITH_CAPTION = List.of(
			new ListingPhotoView(ID, PhotoStatus.READY, SpaceLabel.BEDROOM, CAPTION, DAY, ID, null, AT, null, 1L, null, false,
					true),
			new PhotoCreateCommand(ID, 1, ID, ID, DAY, SpaceLabel.BEDROOM, CAPTION, true, true, true, 1L, "a".repeat(64)),
			new DraftPhotos(1, 0, true, List.of(CAPTION)),
			new ListingPhotoItemResponse(ID, "READY", "BEDROOM", CAPTION, DAY, ID, null, AT, null, 1L, null, false, true),
			new ListingPhotoCreateRequest(ID, ID, "2026-12-21", "BEDROOM", CAPTION, true, true, true, 1L, "a".repeat(64)),
			new ShownPhoto(ID, SpaceLabel.BEDROOM, true, CAPTION, DAY),
			new ReadyPhoto(ID, 1, true, SpaceLabel.BEDROOM, CAPTION, DAY, false),
			new PublicPhotoRow(ID, 1, true, SpaceLabel.BEDROOM, CAPTION, DAY, 1_600, 1_200, 400, 300),
			new ListingPublicPhotoView(ID, 1_600, 1_200, 400, 300, true, CAPTION),
			new ListingPublicPreviewView.Photo(ID, true, CAPTION),
			new ListingPublicPreviewPhotoResponse(ID, true, CAPTION));

	@Test
	void toString_everyRecordWithCaption_captionNotInIt() {
		assertAll(WITH_CAPTION.stream().map(record -> () ->
				assertFalse(record.toString().contains(CAPTION), record.getClass().getSimpleName())));
	}

	@Test
	void records_withCaption_areTheListed() {
		Set<String> found = new ClassFileImporter()
				.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("vn.sunvibe.listing")
				.stream()
				.filter(JavaClass::isRecord)
				.filter(record -> componentsOf(record).anyMatch(name -> name.contains("caption")))
				.map(JavaClass::getName)
				.collect(Collectors.toCollection(TreeSet::new));

		assertEquals(WITH_CAPTION.stream().map(record -> record.getClass().getName())
				.collect(Collectors.toCollection(TreeSet::new)), found);
	}

	private static Stream<String> componentsOf(JavaClass record) {
		return Arrays.stream(record.reflect().getRecordComponents())
				.map(component -> component.getName().toLowerCase(Locale.ROOT));
	}
}
