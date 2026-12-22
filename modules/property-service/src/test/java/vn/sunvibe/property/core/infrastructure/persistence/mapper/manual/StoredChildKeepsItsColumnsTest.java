package vn.sunvibe.property.core.infrastructure.persistence.mapper.manual;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.property.vo.PropertyId;
import vn.sunvibe.property.core.domain.model.rule.PropertyRuleApply;
import vn.sunvibe.property.core.domain.model.rule.RuleCategory;
import vn.sunvibe.property.core.infrastructure.persistence.entity.PropertyDocumentEntity;
import vn.sunvibe.property.core.infrastructure.persistence.entity.PropertyEntity;
import vn.sunvibe.property.core.infrastructure.persistence.entity.PropertyRuleEntity;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * SV-103 (CORE-11): saving a loaded property writes its rule and document rows back, so a column the domain does not
 * read apart must come back as it was stored. A create writes the same text to both name columns; a row of another
 * origin may hold two different ones.
 */
class StoredChildKeepsItsColumnsTest {

    private static final String PROPERTY_ID = "3f2b8c1e-6d4a-4b7e-9a10-5c8d2e7f4a61";
    private static final LocalDateTime AT = LocalDateTime.of(2026, 10, 16, 8, 0);

    @Test
    void rule_nameThatDiffersFromItsCategory_isWrittenBackAsStored() {
        PropertyRuleEntity row = PropertyRuleEntity.builder().id("rule-1").propertyId(PROPERTY_ID).ruleCategoryId(1)
                .ruleName("No large dogs").category("PETS").description("Pet policy").severity("HIGH")
                .isMandatory(false).customNote("Cats are fine").createdAt(AT).build();
        PropertyRuleEntityMapper mapper = new PropertyRuleEntityMapper();

        PropertyRuleEntity again = mapper.toEntity(mapper.toDomain(row));

        assertEquals("No large dogs", again.getRuleName());
        assertEquals("PETS", again.getCategory());
        assertEquals("Pet policy", again.getDescription());
        assertEquals("HIGH", again.getSeverity());
        assertEquals(false, again.getIsMandatory());
    }

    @Test
    void document_nameThatDiffersFromItsType_isWrittenBackAsStored() {
        PropertyDocumentEntity row = PropertyDocumentEntity.builder().id("doc-1").propertyId(PROPERTY_ID)
                .documentTypeId(1).documentName("Red book, page 2").documentType("Land certificate")
                .filePath("/docs/deed.pdf").issueDate(LocalDate.of(2026, 1, 5)).uploadedAt(AT)
                .uploadedBy("01UPLOADER0000000000000000").build();
        PropertyDocumentEntityMapper mapper = new PropertyDocumentEntityMapper();

        PropertyDocumentEntity again = mapper.toEntity(mapper.toDomain(row));

        assertEquals("Red book, page 2", again.getDocumentName());
        assertEquals("Land certificate", again.getDocumentType());
    }

    /** is_mandatory is NOT NULL and the insert callback does not run on an update, so the mapper fills the default. */
    @Test
    void rule_withoutAMandatoryOverride_isWrittenAsMandatory() {
        PropertyRuleApply rule = PropertyRuleApply.createDefault(PropertyId.of(PROPERTY_ID), pets());

        PropertyRuleEntity row = new PropertyRuleEntityMapper().toEntity(rule);

        assertEquals(true, row.getIsMandatory());
        assertEquals("PETS", row.getRuleName());
        assertEquals("PETS", row.getCategory());
    }

    /** SV-103 (CORE-16): the entity's own list defaults hold for a built row too. */
    @Test
    void builtPropertyRow_hasEmptyChildLists() {
        PropertyEntity row = PropertyEntity.builder().build();

        assertEquals(List.of(), row.getImages());
        assertEquals(List.of(), row.getAmenities());
        assertEquals(List.of(), row.getRules());
        assertEquals(List.of(), row.getDocuments());
        assertEquals(List.of(), row.getPriceHistory());
    }

    private static RuleCategory pets() {
        return RuleCategory.load(1, "PETS", "Pet policy", RuleCategory.RuleSeverity.MEDIUM, true, null);
    }
}
