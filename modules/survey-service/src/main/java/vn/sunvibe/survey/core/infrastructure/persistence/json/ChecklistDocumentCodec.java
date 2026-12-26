package vn.sunvibe.survey.core.infrastructure.persistence.json;

import com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.cfg.MapperConfig;
import tools.jackson.databind.introspect.Annotated;
import tools.jackson.databind.introspect.AnnotatedMember;
import tools.jackson.databind.introspect.AnnotatedParameter;
import tools.jackson.databind.introspect.JacksonAnnotationIntrospector;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import vn.sunvibe.survey.core.domain.model.checklist.AmenitiesContent;
import vn.sunvibe.survey.core.application.shared.checklist.SubmissionCanonicalForm;
import vn.sunvibe.survey.core.domain.model.checklist.ChecklistGroup;
import vn.sunvibe.survey.core.domain.model.checklist.EvidenceEntry;
import vn.sunvibe.survey.core.domain.model.checklist.SubmittedSpace;
import vn.sunvibe.survey.core.domain.model.checklist.ChecklistSource;
import vn.sunvibe.survey.core.domain.model.checklist.ConditionContent;
import vn.sunvibe.survey.core.domain.model.checklist.DimensionsContent;
import vn.sunvibe.survey.core.domain.model.checklist.GroupContent;
import vn.sunvibe.survey.core.domain.model.checklist.IdentificationContent;
import vn.sunvibe.survey.core.domain.model.checklist.ObservedPlaceNames;
import vn.sunvibe.survey.core.domain.model.checklist.PartsContent;
import vn.sunvibe.survey.core.domain.model.checklist.SafetyContent;
import vn.sunvibe.survey.core.domain.model.checklist.TermsContent;
import vn.sunvibe.survey.core.domain.model.checklist.unit.GroupDocument;
import vn.sunvibe.survey.core.domain.model.checklist.unit.GroupState;
import vn.sunvibe.survey.core.domain.model.checklist.unit.Tombstone;
import vn.sunvibe.survey.core.domain.model.checklist.unit.UnitKey;
import vn.sunvibe.survey.core.domain.model.checklist.unit.UnitMeta;
import vn.sunvibe.survey.core.domain.policy.checklist.CorrectedUnit;

import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The stored JSON of checklist group documents, takeover checkpoints and corrected units (survey-checklist spec A-3,
 * A-29, plan PD-1): {@code {"schema": 2, "content": {...}, "meta": {"<unitKey>": UnitMeta}, "tombstones": {"<unitKey>":
 * UnitMeta fields + "ownerReport"}, "place": ...}}. Schema 1, written before removed hazards kept their fix report's
 * receiver and date, is still read, its tombstones without report facts; nothing is rewritten. A mapper of its own
 * reads the domain records by their fields in declaration order and fails on unknown and missing keys, so a document
 * written by another template version is never half read; money stays a JSON integer and areas keep their decimal.
 * Stored data that cannot be read is a server fault, never a value in a message.
 *
 * <p>A stored document is history and must stay readable for good (SV-214). When a record that is stored here, or
 * {@link EvidenceEntry}, changes:
 * <ol>
 * <li><b>A new field</b>, never a primitive: list it in {@link #ADDED_FIELDS}. A document without it reads as null and
 * is written back without the key, so the hash of a submitted revision stays what it was. Then:
 * <ul>
 * <li>Make the readers accept the null. A missing {@code Field} or {@code SourcedField} becomes UNKNOWN in {@code
 * InputForm.ofStored}, as the shared wet areas do, never here or in the record: that would change what is written and
 * hashed. Some readers take the stored content as it is: G1 in {@code ReadinessCalculator}, {@code
 * ChecklistViewAssembler} and {@code ChecklistSubmitter}, G4 where the photos a checklist needs are worked out, every
 * group in {@code SurveyIntakeSourceService}. Test an old document in the view, the readiness, a save that changes
 * nothing, the submission and the property intake.</li>
 * <li>In a plain nullable field null also means "left blank". Use a {@code Field} or {@code SourcedField} when it must
 * stay visible that the question was not asked yet.</li>
 * <li>Add it where records are copied by hand: {@code ChecklistUnits}, and for {@link UnitMeta} also {@link Tombstone}
 * and {@link StoredTombstone}.</li>
 * </ul></li>
 * <li><b>A field removed, renamed or given another type or meaning, an enum value removed or renamed:</b> a new schema
 * number, and the content of every older schema converted before it is read into today's records. The branch of schema
 * 1 converts the envelope only. The hash of converted content is another one: keep the stored {@code contentSha256}.
 * Submitted spaces, group versions and corrected units carry no schema, so they only ever get new fields. The round
 * trips of {@code StoredChecklistDocumentTest} then end in the new schema: change what they expect, never the
 * files.</li>
 * <li><b>In every case</b> add a frozen document with the new shape to {@code StoredChecklistDocumentTest} and change
 * none of those it has. An unknown key or enum value always fails: an older server must not read a newer document and
 * drop the key at its next save. So old and new instances do not run side by side over such a change, and there is no
 * rollback after its first write; say so in {@code scripts/ops/README.md}.</li>
 * </ol>
 */
@Component
public class ChecklistDocumentCodec implements SubmissionCanonicalForm {

    /** The document layout written here; a later template version writes another one. */
    static final int SCHEMA = 2;

    /** The layout before tombstones kept report facts (survey-checklist spec A-29): read, never written. */
    static final int SCHEMA_WITHOUT_REPORT_FACTS = 1;

    private static final Map<ChecklistGroup, Class<? extends GroupContent>> CONTENT = Map.of(
            ChecklistGroup.IDENTIFICATION, IdentificationContent.class, ChecklistGroup.PARTS, PartsContent.class,
            ChecklistGroup.DIMENSIONS, DimensionsContent.class, ChecklistGroup.CONDITION, ConditionContent.class,
            ChecklistGroup.SAFETY, SafetyContent.class, ChecklistGroup.AMENITIES, AmenitiesContent.class,
            ChecklistGroup.TERMS, TermsContent.class);

    /** A field a stored record got after documents without it were stored: the record and its component's name. */
    record AddedField(Class<? extends Record> type, String name) {

        AddedField {
            // a primitive has no null: an old document would read as 0 or false
            if (Arrays.stream(type.getRecordComponents()).noneMatch(component -> component.getName().equals(name)
                    && !component.getType().isPrimitive())) {
                throw new IllegalArgumentException(type.getSimpleName() + " has no nullable component " + name + ".");
            }
        }
    }

    /** Every {@link AddedField}; none so far. Never remove one: the documents without the field stay. */
    static final Set<AddedField> ADDED_FIELDS = Set.of();

    private final JsonMapper mapper;

    public ChecklistDocumentCodec() {
        this(ADDED_FIELDS);
    }

    ChecklistDocumentCodec(Set<AddedField> addedFields) {
        this.mapper = mapper(addedFields);
    }

    private static JsonMapper mapper(Set<AddedField> addedFields) {
        return JsonMapper.builder()
                .annotationIntrospector(new AddedFields(addedFields))
                .changeDefaultVisibility(visibility -> visibility
                        .withVisibility(PropertyAccessor.ALL, Visibility.NONE)
                        .withVisibility(PropertyAccessor.FIELD, Visibility.ANY)
                        .withVisibility(PropertyAccessor.CREATOR, Visibility.ANY))
                .disable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                // a missing key fails through AddedFields, which knows the exceptions; this feature knows none
                .disable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                // Content goes through a tree: decimals stay BigDecimal with their scale (pins 6, areas 1), never a
                // double, so a stored value compares equal to the same value sent again (survey-checklist spec A-17)
                .enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
                .build();
    }

    /** Makes every field of a stored record required, except the added ones, which are left out while they are null. */
    private static final class AddedFields extends JacksonAnnotationIntrospector {

        private static final JsonInclude.Value NOT_NULL = JsonInclude.Value.construct(JsonInclude.Include.NON_NULL,
                JsonInclude.Include.ALWAYS);

        private final Set<AddedField> added;

        private AddedFields(Set<AddedField> added) {
            this.added = Set.copyOf(added);
        }

        @Override
        public Boolean hasRequiredMarker(MapperConfig<?> config, AnnotatedMember member) {
            return !isAdded(member);
        }

        @Override
        public JsonInclude.Value findPropertyInclusion(MapperConfig<?> config, Annotated annotated) {
            return annotated instanceof AnnotatedMember member && isAdded(member) ? NOT_NULL
                    : super.findPropertyInclusion(config, annotated);
        }

        private boolean isAdded(AnnotatedMember member) {
            RecordComponent[] components = member.getDeclaringClass().getRecordComponents();
            if (components == null) {
                return false;
            }
            // a creator parameter has no name of its own; the canonical constructor has them in component order
            String name = member instanceof AnnotatedParameter parameter ? components[parameter.getIndex()].getName()
                    : member.getName();
            return added.stream().anyMatch(field -> field.type() == member.getDeclaringClass()
                    && field.name().equals(name));
        }
    }

    /** Writes one scalar of the canonical form. */
    private static final JsonMapper CANONICAL = JsonMapper.builder().build();

    /** The stored layout of a group document. */
    record StoredDocument(int schema, JsonNode content, Map<String, UnitMeta> meta,
                          Map<String, StoredTombstone> tombstones, ObservedPlaceNames place) {
    }

    /** The stored layout of a tombstone: the {@link UnitMeta} fields and a removed hazard's report facts or null. */
    record StoredTombstone(String enteredByUserId, Instant enteredAt, String observedByUserId, LocalDate observedOn,
                           String formField, ChecklistSource lastSource, Long correctionSaveId,
                           Tombstone.OwnerReportFacts ownerReport) {
    }

    /** The schema 1 layout of a group document: its tombstones are plain metadata. */
    record StoredDocumentWithoutReportFacts(int schema, JsonNode content, Map<String, UnitMeta> meta,
                                            Map<String, UnitMeta> tombstones, ObservedPlaceNames place) {
    }

    /** The stored layout of one group of a checkpoint. */
    record StoredGroup(long version, Instant updatedAt, String updatedByUserId, JsonNode document) {
    }

    /** The stored layout of a checkpoint: every stored group by its enum name. */
    record StoredSnapshot(int schema, Map<String, StoredGroup> groups) {
    }

    public String write(GroupDocument document) {
        return mapper.writeValueAsString(stored(document));
    }

    public GroupDocument read(ChecklistGroup group, String json) {
        try {
            return document(group, mapper.readTree(json));
        } catch (JacksonException e) {
            throw unreadable(e);
        }
    }

    public String writeSnapshot(Map<ChecklistGroup, GroupState> groups) {
        Map<String, StoredGroup> stored = new LinkedHashMap<>();
        groups.forEach((group, state) -> stored.put(group.name(), new StoredGroup(state.version(), state.updatedAt(),
                state.updatedByUserId(), mapper.valueToTree(stored(state.document())))));
        return mapper.writeValueAsString(new StoredSnapshot(SCHEMA, stored));
    }

    public Map<ChecklistGroup, GroupState> readSnapshot(String json) {
        try {
            StoredSnapshot snapshot = mapper.readValue(json, StoredSnapshot.class);
            requireSchema(snapshot.schema());
            Map<ChecklistGroup, GroupState> groups = new EnumMap<>(ChecklistGroup.class);
            snapshot.groups().forEach((name, group) -> {
                ChecklistGroup key = ChecklistGroup.valueOf(name);
                groups.put(key, new GroupState(document(key, group.document()), group.version(), group.updatedAt(),
                        group.updatedByUserId()));
            });
            return groups;
        } catch (JacksonException | IllegalArgumentException e) {
            throw unreadable(e);
        }
    }

    /**
     * survey-checklist submission plan PD-1: each content goes through the same tree as a stored document, so decimals
     * keep their scale and a value hashes as it is stored; keys are sorted at every level.
     */
    @Override
    public String of(Map<ChecklistGroup, GroupContent> groups, List<EvidenceEntry> evidence) {
        ObjectNode root = mapper.createObjectNode();
        ObjectNode contents = root.putObject("groups");
        new java.util.TreeMap<>(groups).forEach((group, content) -> contents.set(group.name(),
                mapper.valueToTree(content)));
        ArrayNode entries = root.putArray("evidence");
        evidence.stream().sorted(java.util.Comparator.comparing(EvidenceEntry::mediaId))
                .forEach(entry -> entries.add(mapper.<JsonNode>valueToTree(entry)));
        return canonical(root);
    }

    /** One JSON text with the keys of every object sorted and every decimal in plain notation. */
    private static String canonical(JsonNode node) {
        if (node.isObject()) {
            java.util.TreeMap<String, JsonNode> sorted = new java.util.TreeMap<>();
            node.properties().forEach(entry -> sorted.put(entry.getKey(), entry.getValue()));
            StringBuilder text = new StringBuilder("{");
            String separator = "";
            for (Map.Entry<String, JsonNode> entry : sorted.entrySet()) {
                text.append(separator).append(CANONICAL.writeValueAsString(entry.getKey())).append(':')
                        .append(canonical(entry.getValue()));
                separator = ",";
            }
            return text.append('}').toString();
        }
        if (node.isArray()) {
            StringBuilder text = new StringBuilder("[");
            String separator = "";
            for (JsonNode item : node) {
                text.append(separator).append(canonical(item));
                separator = ",";
            }
            return text.append(']').toString();
        }
        if (node.isBigDecimal()) {
            return node.decimalValue().toPlainString();
        }
        return CANONICAL.writeValueAsString(node);
    }

    /** The spaces of a submission (survey-checklist submission spec 4.3). */
    public String writeSubmittedSpaces(List<SubmittedSpace> spaces) {
        return mapper.writeValueAsString(spaces);
    }

    public List<SubmittedSpace> readSubmittedSpaces(String json) {
        try {
            return mapper.readValue(json, new TypeReference<List<SubmittedSpace>>() {
            });
        } catch (JacksonException e) {
            throw unreadable(e);
        }
    }

    /** The group versions of a submission, by group name (survey-checklist submission spec 4.3). */
    public String writeGroupVersions(Map<ChecklistGroup, Long> versions) {
        return mapper.writeValueAsString(new java.util.TreeMap<>(versions));
    }

    public Map<ChecklistGroup, Long> readGroupVersions(String json) {
        try {
            return mapper.readValue(json, new TypeReference<Map<ChecklistGroup, Long>>() {
            });
        } catch (JacksonException e) {
            throw unreadable(e);
        }
    }

    public String writeCorrectedUnits(List<CorrectedUnit> units) {
        return mapper.writeValueAsString(units);
    }

    public List<CorrectedUnit> readCorrectedUnits(String json) {
        try {
            return mapper.readValue(json, new TypeReference<List<CorrectedUnit>>() {
            });
        } catch (JacksonException e) {
            throw unreadable(e);
        }
    }

    private StoredDocument stored(GroupDocument document) {
        Map<String, StoredTombstone> tombstones = new LinkedHashMap<>();
        document.tombstones().forEach((key, tombstone) -> tombstones.put(key.value(), new StoredTombstone(
                tombstone.enteredByUserId(), tombstone.enteredAt(), tombstone.observedByUserId(),
                tombstone.observedOn(), tombstone.formField(), tombstone.lastSource(), tombstone.correctionSaveId(),
                tombstone.ownerReportOrNull())));
        return new StoredDocument(SCHEMA, mapper.valueToTree(document.content()), keys(document.meta()), tombstones,
                document.placeNamesOrNull());
    }

    /** A stored document in the layout its own {@code schema} names. */
    private GroupDocument document(ChecklistGroup group, JsonNode stored) {
        JsonNode schema = stored.get("schema");
        if (schema == null || !schema.isInt()) {
            throw new IllegalStateException("Stored checklist document has no schema.");
        }
        requireSchema(schema.intValue());
        Map<UnitKey, Tombstone> tombstones = new LinkedHashMap<>();
        if (schema.intValue() == SCHEMA_WITHOUT_REPORT_FACTS) {
            StoredDocumentWithoutReportFacts old = mapper.treeToValue(stored, StoredDocumentWithoutReportFacts.class);
            unitKeys(old.tombstones()).forEach((key, meta) -> tombstones.put(key, Tombstone.of(meta)));
            return new GroupDocument(group, content(group, old.content()), unitKeys(old.meta()), tombstones,
                    old.place());
        }
        StoredDocument document = mapper.treeToValue(stored, StoredDocument.class);
        document.tombstones().forEach((key, tombstone) -> tombstones.put(UnitKey.of(key), new Tombstone(
                tombstone.enteredByUserId(), tombstone.enteredAt(), tombstone.observedByUserId(),
                tombstone.observedOn(), tombstone.formField(), tombstone.lastSource(), tombstone.correctionSaveId(),
                tombstone.ownerReport())));
        return new GroupDocument(group, content(group, document.content()), unitKeys(document.meta()), tombstones,
                document.place());
    }

    private GroupContent content(ChecklistGroup group, JsonNode content) {
        return mapper.treeToValue(content, CONTENT.get(group));
    }

    private static void requireSchema(int schema) {
        if (schema != SCHEMA && schema != SCHEMA_WITHOUT_REPORT_FACTS) {
            throw new IllegalStateException("Stored checklist document has schema " + schema + ", expected "
                    + SCHEMA_WITHOUT_REPORT_FACTS + " or " + SCHEMA + ".");
        }
    }

    private static Map<String, UnitMeta> keys(Map<UnitKey, UnitMeta> meta) {
        Map<String, UnitMeta> stored = new LinkedHashMap<>();
        meta.forEach((key, value) -> stored.put(key.value(), value));
        return stored;
    }

    private static Map<UnitKey, UnitMeta> unitKeys(Map<String, UnitMeta> stored) {
        Map<UnitKey, UnitMeta> meta = new LinkedHashMap<>();
        stored.forEach((key, value) -> meta.put(UnitKey.of(key), value));
        return meta;
    }

    /** The cause names the broken token at most; stored values never reach the message. */
    private static IllegalStateException unreadable(Exception cause) {
        return new IllegalStateException("Stored checklist document cannot be read: " + cause.getClass()
                .getSimpleName(), null);
    }
}
