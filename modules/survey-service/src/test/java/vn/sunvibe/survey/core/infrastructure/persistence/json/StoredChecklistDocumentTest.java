package vn.sunvibe.survey.core.infrastructure.persistence.json;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import vn.sunvibe.survey.core.domain.model.checklist.ChecklistGroup;
import vn.sunvibe.survey.core.domain.model.checklist.EvidenceEntry;
import vn.sunvibe.survey.core.domain.model.checklist.GroupContent;
import vn.sunvibe.survey.core.domain.model.checklist.ObservedPlaceNames;
import vn.sunvibe.survey.core.domain.model.checklist.SourcedField;
import vn.sunvibe.survey.core.domain.model.checklist.SubmittedSpace;
import vn.sunvibe.survey.core.domain.model.checklist.TermsCommon;
import vn.sunvibe.survey.core.domain.model.checklist.TermsContent;
import vn.sunvibe.survey.core.domain.model.checklist.unit.GroupDocument;
import vn.sunvibe.survey.core.domain.model.checklist.unit.Tombstone;
import vn.sunvibe.survey.core.domain.model.checklist.unit.UnitMeta;
import vn.sunvibe.survey.core.domain.model.media.EvidenceCategory;
import vn.sunvibe.survey.core.domain.policy.checklist.CorrectedUnit;
import vn.sunvibe.survey.core.domain.policy.checklist.SubmissionHash;
import vn.sunvibe.survey.core.infrastructure.persistence.json.ChecklistDocumentCodec.AddedField;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SV-214: checklist JSON that is already stored stays readable when its records change. The files under {@code
 * checklist/stored} were written by the server of 2026-12-22 (schema 2). They stand for production rows: never edit or
 * regenerate one, only add. When a test here fails after a change to a stored record, follow the rule in the Javadoc of
 * {@link ChecklistDocumentCodec}.
 */
class StoredChecklistDocumentTest {

    /** The frozen group documents by file name. Add one for each new shape. */
    private static final Map<String, ChecklistGroup> DOCUMENTS = ChecklistGroup.stored().stream()
            .collect(Collectors.toMap(ChecklistGroup::name, Function.identity()));

    private static final ChecklistDocumentCodec CODEC = new ChecklistDocumentCodec();
    /** Stands for a field added today: documents stored before it do not have the key. */
    private static final AddedField ADDED = new AddedField(TermsCommon.class, "handoverMaintenance");
    private static final ChecklistDocumentCodec AFTER_THE_ADDITION = new ChecklistDocumentCodec(
            Stream.concat(ChecklistDocumentCodec.ADDED_FIELDS.stream(), Stream.of(ADDED)).collect(Collectors.toSet()));
    private static final JsonMapper TREE = JsonMapper.builder().enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES).build();
    private static final List<EvidenceEntry> EVIDENCE = List.of(new EvidenceEntry("01JMEDIA000000000000000001",
            EvidenceCategory.EXTERIOR_ACCESS, "01JSPACE000000000000000001", "P101", "ab".repeat(32)));
    /** The {@code contentSha256} a submission of the frozen contents and that photo was stored with. */
    private static final String STORED_HASH = "6fd173047b05c894dcd8a36d21ec5e6f2e0b584867b3816aadefaa48c7604988";

    // ==================== frozen documents ====================

    @Test
    void everyGroup_isReadAndWrittenBackAsStored() {
        DOCUMENTS.forEach((file, group) -> assertEquals(stored(file), CODEC.write(CODEC.read(group, stored(file))),
                file));
    }

    @Test
    void checkpointSpacesAndCorrectedUnits_areReadAndWrittenBackAsStored() {
        assertEquals(stored("CHECKPOINT"), CODEC.writeSnapshot(CODEC.readSnapshot(stored("CHECKPOINT"))));
        assertEquals(stored("SUBMITTED_SPACES"),
                CODEC.writeSubmittedSpaces(CODEC.readSubmittedSpaces(stored("SUBMITTED_SPACES"))));
        assertEquals(stored("CORRECTED_UNITS"),
                CODEC.writeCorrectedUnits(CODEC.readCorrectedUnits(stored("CORRECTED_UNITS"))));
    }

    @Test
    void submittedRevision_hashIsStillReproduced() {
        assertEquals(STORED_HASH, SubmissionHash.of(CODEC.of(contents(CODEC, stored("TERMS")), EVIDENCE)));
    }

    /**
     * The frozen documents stand for every record that is stored: each of its fields has a value in one of them. A new
     * record or field needs a frozen document that holds it, or nothing would notice its later loss.
     */
    @Test
    void everyFieldOfEveryStoredRecord_hasAValueInAFrozenDocument() {
        Set<String> filled = new TreeSet<>();
        DOCUMENTS.forEach((file, group) -> {
            GroupDocument document = CODEC.read(group, stored(file));
            collectFilled(document.content(), filled);
            collectFilled(document.placeNamesOrNull(), filled);
            document.meta().values().forEach(meta -> collectFilled(meta, filled));
            document.tombstones().values().forEach(tombstone -> collectFilled(tombstone, filled));
        });
        collectFilled(CODEC.readSubmittedSpaces(stored("SUBMITTED_SPACES")), filled);
        collectFilled(CODEC.readCorrectedUnits(stored("CORRECTED_UNITS")), filled);
        collectFilled(EVIDENCE, filled);

        Set<String> missing = new TreeSet<>();
        storedTypes().stream().filter(Class::isRecord).forEach(type -> {
            for (RecordComponent component : type.getRecordComponents()) {
                missing.add(type.getSimpleName() + "." + component.getName());
            }
        });
        missing.removeAll(filled);

        assertEquals(Set.of(), missing);
    }

    /**
     * Stored rows hold these names. A value that is gone or renamed makes them unreadable, so it needs a new schema; a
     * new value is added to the file.
     */
    @Test
    void everyStoredEnumValue_isStillKnown() {
        Map<String, Set<String>> known = new TreeMap<>();
        storedTypes().stream().filter(Class::isEnum).forEach(type -> known.put(type.getSimpleName(),
                Arrays.stream(type.getEnumConstants()).map(value -> ((Enum<?>) value).name())
                        .collect(Collectors.toCollection(TreeSet::new))));
        Map<String, Set<String>> stored = new TreeMap<>();
        TREE.readTree(stored("ENUM_VALUES")).properties().forEach(entry -> {
            Set<String> names = new TreeSet<>();
            entry.getValue().forEach(name -> names.add(name.asString()));
            stored.put(entry.getKey(), names);
        });

        assertEquals(stored, known);
    }

    // ==================== a field added later ====================

    /** The failure of SV-214, and what still happens to a new field nobody listed. */
    @Test
    void documentWithoutTheField_fieldNotListed_failsToRead() {
        assertThrows(IllegalStateException.class, () -> CODEC.read(ChecklistGroup.TERMS, storedBeforeTheAddition()));
    }

    @Test
    void documentWithoutTheField_readsAsNull_theRestAsStored() {
        TermsContent whole = terms(CODEC.read(ChecklistGroup.TERMS, stored("TERMS")));

        GroupDocument read = AFTER_THE_ADDITION.read(ChecklistGroup.TERMS, storedBeforeTheAddition());

        assertNotNull(whole.common().handoverMaintenance());
        assertNull(terms(read).common().handoverMaintenance());
        assertEquals(whole.common().pets(), terms(read).common().pets());
        assertEquals(whole.spaces(), terms(read).spaces());
    }

    @Test
    void checkpointWithoutTheField_readsAsNull() {
        ObjectNode checkpoint = (ObjectNode) TREE.readTree(stored("CHECKPOINT"));
        ((ObjectNode) checkpoint.at("/groups/TERMS/document/content/common")).remove(ADDED.name());

        assertNull(terms(AFTER_THE_ADDITION.readSnapshot(checkpoint.toString()).get(ChecklistGroup.TERMS).document())
                .common().handoverMaintenance());
    }

    /** An old document gains no key by being saved, so a server from before the addition still reads it. */
    @Test
    void documentWithoutTheField_isWrittenBackAsStored() {
        String stored = storedBeforeTheAddition();

        assertEquals(stored, AFTER_THE_ADDITION.write(AFTER_THE_ADDITION.read(ChecklistGroup.TERMS, stored)));
    }

    /** A revision submitted before the addition: its hash was taken over JSON without the key. */
    @Test
    void revisionSubmittedBeforeTheAddition_hashIsStillReproduced() {
        String withoutKey = CODEC.of(contents(CODEC, stored("TERMS")), EVIDENCE).replace(
                "\"handoverMaintenance\":" + canonicalHandover() + ",", "");
        assertFalse(withoutKey.contains(ADDED.name()));

        assertEquals(SubmissionHash.of(withoutKey), SubmissionHash.of(AFTER_THE_ADDITION.of(
                contents(AFTER_THE_ADDITION, storedBeforeTheAddition()), EVIDENCE)));
    }

    @Test
    void addedFieldWithAValue_isStoredHashedAndReadLikeAnyOther() {
        String stored = stored("TERMS");

        assertEquals(stored, AFTER_THE_ADDITION.write(AFTER_THE_ADDITION.read(ChecklistGroup.TERMS, stored)));
        assertEquals(STORED_HASH, SubmissionHash.of(AFTER_THE_ADDITION.of(contents(AFTER_THE_ADDITION, stored),
                EVIDENCE)));
    }

    // ==================== nothing else is let through ====================

    /** A damaged document is never half read: only a listed field may be missing, in every record at every depth. */
    @Test
    void anyOtherMissingKey_failsToRead() {
        int[] removed = {0};
        everyStoredShape((file, read) -> {
            JsonNode root = TREE.readTree(stored(file));
            for (String path : recordKeys(root, "")) {
                if (path.endsWith("/content/common/" + ADDED.name())) {
                    continue;
                }
                JsonNode damaged = root.deepCopy();
                int name = path.lastIndexOf('/');
                ((ObjectNode) damaged.at(path.substring(0, name))).remove(path.substring(name + 1));

                assertThrows(IllegalStateException.class, () -> read.accept(damaged.toString()),
                        file + " without " + path);
                removed[0]++;
            }
        });
        assertTrue(removed[0] > 600, "keys tried: " + removed[0]);
    }

    /** The key of a newer server: read by an older one it would be lost at the next save. */
    @Test
    void unknownKeyInAnyRecord_failsToRead() {
        everyStoredShape((file, read) -> {
            JsonNode root = TREE.readTree(stored(file));
            for (String path : recordKeys(root, "")) {
                JsonNode newer = root.deepCopy();
                ((ObjectNode) newer.at(path.substring(0, path.lastIndexOf('/')))).put("addedLater", 1);

                assertThrows(IllegalStateException.class, () -> read.accept(newer.toString()),
                        file + " with a new key beside " + path);
            }
        });
    }

    /** A misspelt name would let nothing through and hide the mistake until an old document is read. */
    @Test
    void addedField_thatIsNoComponentOfItsRecord_isRefused() {
        assertThrows(IllegalArgumentException.class, () -> new AddedField(TermsCommon.class, "handover"));
    }

    /** An old document would read as 0 or false, a value nobody gave. */
    @Test
    void addedField_ofAPrimitiveType_isRefused() {
        assertThrows(IllegalArgumentException.class, () -> new AddedField(ChecklistDocumentCodec.StoredGroup.class,
                "version"));
    }

    // ==================== helpers ====================

    /** Every frozen file with the read of its shape. */
    private static void everyStoredShape(BiConsumer<String, Consumer<String>> check) {
        DOCUMENTS.forEach((file, group) -> check.accept(file, json -> AFTER_THE_ADDITION.read(group, json)));
        check.accept("CHECKPOINT", AFTER_THE_ADDITION::readSnapshot);
        check.accept("SUBMITTED_SPACES", AFTER_THE_ADDITION::readSubmittedSpaces);
        check.accept("CORRECTED_UNITS", AFTER_THE_ADDITION::readCorrectedUnits);
    }

    /** The fields that have a value in this record and below, as Type.field. */
    private static void collectFilled(Object value, Set<String> filled) {
        if (value instanceof List<?> list) {
            list.forEach(item -> collectFilled(item, filled));
        } else if (value instanceof Record item) {
            for (RecordComponent component : item.getClass().getRecordComponents()) {
                try {
                    Object field = component.getAccessor().invoke(item);
                    if (field != null) {
                        filled.add(item.getClass().getSimpleName() + "." + component.getName());
                        collectFilled(field, filled);
                    }
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
    }

    /** Every record and enum the stored JSON is read into, found from the fields of the records. */
    private static Set<Class<?>> storedTypes() {
        Set<Class<?>> types = new LinkedHashSet<>();
        Arrays.stream(GroupContent.class.getPermittedSubclasses()).forEach(type -> addTypes(type, types));
        List.of(UnitMeta.class, Tombstone.class, ObservedPlaceNames.class, SubmittedSpace.class, CorrectedUnit.class,
                EvidenceEntry.class, ChecklistGroup.class).forEach(type -> addTypes(type, types));
        return types;
    }

    private static void addTypes(Type type, Set<Class<?>> types) {
        if (type instanceof ParameterizedType generic) {
            addTypes(generic.getRawType(), types);
            Arrays.stream(generic.getActualTypeArguments()).forEach(argument -> addTypes(argument, types));
        } else if (type instanceof Class<?> found && (found.isRecord() || found.isEnum()) && types.add(found)
                && found.isRecord()) {
            Arrays.stream(found.getRecordComponents()).forEach(component -> addTypes(component.getGenericType(),
                    types));
        }
    }

    private static String storedBeforeTheAddition() {
        ObjectNode document = (ObjectNode) TREE.readTree(stored("TERMS"));
        assertNotNull(((ObjectNode) document.at("/content/common")).remove(ADDED.name()));
        return document.toString();
    }

    private static String canonicalHandover() {
        SourcedField<String> field = terms(CODEC.read(ChecklistGroup.TERMS, stored("TERMS"))).common()
                .handoverMaintenance();
        return "{\"confirmedOn\":\"" + field.confirmedOn() + "\",\"naReason\":null,\"receivedByUserId\":\""
                + field.receivedByUserId() + "\",\"relayBasis\":\"" + field.relayBasis() + "\",\"source\":\""
                + field.source() + "\",\"state\":\"" + field.state() + "\",\"value\":\"" + field.value() + "\"}";
    }

    private static TermsContent terms(GroupDocument document) {
        return (TermsContent) document.content();
    }

    private static Map<ChecklistGroup, GroupContent> contents(ChecklistDocumentCodec codec, String terms) {
        Map<ChecklistGroup, GroupContent> contents = new EnumMap<>(ChecklistGroup.class);
        for (ChecklistGroup group : ChecklistGroup.stored()) {
            contents.put(group, codec.read(group, group == ChecklistGroup.TERMS ? terms : stored(group.name()))
                    .content());
        }
        return contents;
    }

    /** The JSON pointer of every key that is a record's field; the keys of the unit maps and of the groups are data. */
    private static List<String> recordKeys(JsonNode node, String path) {
        List<String> keys = new ArrayList<>();
        if (node.isObject()) {
            boolean map = path.equals("/groups") || path.matches("(/groups/\\w+/document)?/(meta|tombstones)");
            node.properties().forEach(entry -> {
                String key = path + "/" + entry.getKey().replace("~", "~0").replace("/", "~1");
                if (!map) {
                    keys.add(key);
                }
                keys.addAll(recordKeys(entry.getValue(), key));
            });
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                keys.addAll(recordKeys(node.get(i), path + "/" + i));
            }
        }
        return keys;
    }

    private static String stored(String name) {
        try (InputStream file = StoredChecklistDocumentTest.class.getResourceAsStream("/checklist/stored/" + name
                + ".json")) {
            return new String(file.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
