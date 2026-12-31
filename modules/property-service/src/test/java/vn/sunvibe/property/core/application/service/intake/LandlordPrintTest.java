package vn.sunvibe.property.core.application.service.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.application.command.LandlordEvidenceCommand;
import vn.sunvibe.property.core.application.usecase.intake.IntakePreviewView;
import vn.sunvibe.property.core.application.usecase.intake.InventoryCaseView;
import vn.sunvibe.property.core.application.usecase.intake.LandlordView;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContext;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationAnswer;
import vn.sunvibe.property.core.presentation.dto.request.intake.CaseDecisionRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.LandlordEvidenceRequest;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.RecordComponent;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A record with a landlord's values prints none of them, so no log line or message can (property-create paper-owner spec 9.3). */
class LandlordPrintTest {

    private static final String MARK = "MARKED";
    private static final LocalDate MARKED_DATE = LocalDate.of(2044, 4, 4);
    private static final Instant MARKED_TIME = Instant.parse("2044-05-05T05:05:05Z");
    /** An id of evidence and a state name nobody. */
    private static final List<String> MAY_BE_PRINTED = List.of("proofId", "state", "recordState");

    /** The records of the class's package, nested ones too, so a new one is asked without an entry here. */
    private static List<Class<?>> recordsBeside(Class<?> one, Predicate<String> name) throws Exception {
        List<Class<?>> records = new ArrayList<>();
        try (Stream<Path> files = Files.list(packageDirectory(one))) {
            for (String file : files.map(path -> path.getFileName().toString()).filter(each -> each.endsWith(".class")).toList()) {
                Class<?> type = Class.forName(one.getPackageName() + "." + file.substring(0, file.length() - ".class".length()));
                if (type.isRecord() && name.test(type.getSimpleName())) {
                    records.add(type);
                }
            }
        }
        assertTrue(records.contains(one), "the search does not find " + one);
        return records;
    }

    private static Path packageDirectory(Class<?> one) throws URISyntaxException, IOException {
        return Path.of(one.getResource(one.getSimpleName() + ".class").toURI()).getParent();
    }

    private static Object marked(Class<?> type, String name) throws Exception {
        if (type == String.class) {
            return MARK + name;
        }
        if (type == LocalDate.class) {
            return MARKED_DATE;
        }
        if (type == Long.class || type == long.class) {
            return 7L;
        }
        if (type == Integer.class || type == int.class) {
            return 7;
        }
        if (type == Boolean.class || type == boolean.class) {
            return true;
        }
        if (type == List.class) {
            return List.of(MARK + name);
        }
        if (type == Instant.class) {
            return MARKED_TIME;
        }
        if (type.isEnum()) {
            return type.getEnumConstants()[0];
        }
        if (type.isRecord()) {
            return filled(type);
        }
        throw new AssertionError("No marked value for " + type + " " + name);
    }

    private static Object filled(Class<?> type) throws Exception {
        RecordComponent[] components = type.getRecordComponents();
        Constructor<?> constructor = type.getDeclaredConstructor(
                Arrays.stream(components).map(RecordComponent::getType).toArray(Class<?>[]::new));
        constructor.setAccessible(true);
        Object[] values = new Object[components.length];
        for (int i = 0; i < values.length; i++) {
            values[i] = marked(components[i].getType(), components[i].getName());
        }
        return constructor.newInstance(values);
    }

    @Test
    void newRecords_printNothingPrivate() throws Exception {
        List<Class<?>> records = new ArrayList<>();
        records.addAll(recordsBeside(LandlordEvidenceRequest.class, name -> true));
        records.addAll(recordsBeside(LandlordEvidenceCommand.class,
                name -> Stream.of("Landlord", "Paper", "CaseOwner", "OldConfirmation").anyMatch(name::startsWith)));
        records.add(LandlordView.class);
        records.add(LandlordView.Managed.class);
        records.addAll(List.of(PaperCheckContext.class, PaperCheckContext.Signals.class, PaperCheckContext.Refusal.class));
        records.addAll(List.of(PaperCheckContext.Recheck.class, PaperCheckContext.Papers.class, PaperCheckContext.Paper.class,
                PaperCheckContext.PhoneNotes.class, PaperCheckContext.PhoneNote.class,
                PaperCheckContext.AccountConfirmations.class, PaperCheckContext.AccountAnswer.class));

        for (Class<?> type : records) {
            assertPrintsNothingPrivate(type);
        }
    }

    /** A stored answer about old confirmations prints its ids, the answer and its times, and nothing that anybody typed. */
    @Test
    void oldConfirmationAnswer_print_hidesItsWords() throws Exception {
        String printed = filled(OldConfirmationAnswer.class).toString();

        assertTrue(printed.contains(MARK + "leadId"), printed);
        assertFalse(printed.replace(MARK + "leadId", "").contains(MARK), printed);
    }

    @Test
    void contextBuilder_print_hidesTheLandlord() {
        String printed = PaperCheckContext.builder().storedName(MARK + "name").storedPhone(MARK + "phone").toString();

        assertFalse(printed.contains(MARK), printed);
    }

    private static void assertPrintsNothingPrivate(Class<?> type, String... alsoPrinted) throws Exception {
        String printed = filled(type).toString();
        String rest = printed;
        for (String name : Stream.concat(MAY_BE_PRINTED.stream(), Stream.of(alsoPrinted)).toList()) {
            rest = rest.replace(MARK + name, "");
        }
        for (String value : List.of(MARK, MARKED_DATE.toString(), MARKED_TIME.toString())) {
            assertFalse(rest.contains(value), printed);
        }
    }

    @Test
    void preview_print_hidesTheLandlord() throws Exception {
        assertPrintsNothingPrivate(IntakePreviewView.class);
        assertPrintsNothingPrivate(IntakePreviewView.Landlord.class);
    }

    /** The words of a decision that carries an answer are about the landlords. */
    @Test
    void caseDecision_print_hidesItsWords() throws Exception {
        assertPrintsNothingPrivate(CaseDecisionRequest.class, "outcome", "proceedingIntakeId", "ownerAnswer");
    }

    @Test
    void caseView_print_hidesNames() throws Exception {
        for (Class<?> type : List.of(InventoryCaseView.class, InventoryCaseView.OwnerSide.class,
                InventoryCaseView.OwnerAnswer.class, InventoryCaseView.Owner.class)) {
            assertPrintsNothingPrivate(type, "caseId", "kind");
        }
        assertPrintsNothingPrivate(InventoryCaseView.SurveyedPlace.class, "leadCode");
    }
}
