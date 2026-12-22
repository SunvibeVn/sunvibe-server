package vn.sunvibe.acquisition.core.presentation.validation;

import org.junit.jupiter.api.Test;
import vn.sunvibe.acquisition.core.presentation.dto.request.OwnerIntakeRequest;

import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SV-087: PostgreSQL refuses U+0000, so every text of a request body refuses it first. */
class StorableTextTest {

    /** Ids looked up only when they are a well-formed lead id; a malformed one has its own uniform answer. */
    private static final List<String> CHECKED_AS_LEAD_ID = List.of("ChangeLeadStatusRequest.duplicateOfLeadId",
            "LeadVersionInput.leadId");

    private final StorableText.Validator validator = new StorableText.Validator();

    @Test
    void isValid_nulAnywhere_isRefused() {
        for (String text : List.of("\u0000", "a\u0000", "\u0000a", "a\u0000b")) {
            assertFalse(validator.isValid(text, null));
        }
    }

    @Test
    void isValid_anyOtherText_passes() {
        for (String text : List.of("", "Đã gọi\nhẹn chiều", "\t\u0001\uFFFF", "😀")) {
            assertTrue(validator.isValid(text, null));
        }
        assertTrue(validator.isValid(null, null));
    }

    /** A new text field of a request without the check would bring the 500 back. */
    @Test
    void everyTextOfARequestBody_carriesTheCheck() throws Exception {
        List<String> unchecked = new ArrayList<>();
        int checked = 0;
        for (Class<?> type : requestRecords()) {
            for (RecordComponent component : type.getRecordComponents()) {
                if (!component.getGenericType().getTypeName().contains("java.lang.String")) {
                    continue;
                }
                if (type.getDeclaredField(component.getName()).isAnnotationPresent(StorableText.class)) {
                    checked++;
                } else {
                    unchecked.add(type.getSimpleName() + "." + component.getName());
                }
            }
        }

        assertEquals(CHECKED_AS_LEAD_ID, unchecked.stream().sorted().toList());
        assertTrue(checked >= 20, "only " + checked + " text fields found");
    }

    private static List<Class<?>> requestRecords() throws Exception {
        String packageName = OwnerIntakeRequest.class.getPackageName();
        Path root = Path.of(OwnerIntakeRequest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<Class<?>> records = new ArrayList<>();
        try (Stream<Path> files = Files.list(root.resolve(packageName.replace('.', '/')))) {
            for (Path file : files.toList()) {
                String name = file.getFileName().toString();
                if (name.endsWith(".class")) {
                    Class<?> type = Class.forName(packageName + "." + name.substring(0, name.length() - 6));
                    if (type.isRecord()) {
                        records.add(type);
                    }
                }
            }
        }
        return records;
    }
}
