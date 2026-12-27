package vn.sunvibe.property.core.infrastructure.persistence.mapper.manual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static vn.sunvibe.shared.testsupport.StoredColumns.expected;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import vn.sunvibe.property.core.domain.model.amenity.AmenityType;
import vn.sunvibe.property.core.domain.model.amenity.PropertyAmenityApply;
import vn.sunvibe.property.core.domain.model.area.Province;
import vn.sunvibe.property.core.domain.model.area.Ward;
import vn.sunvibe.property.core.domain.model.area.WardType;
import vn.sunvibe.property.core.domain.model.document.DocumentType;
import vn.sunvibe.property.core.domain.model.document.PropertyDocument;
import vn.sunvibe.property.core.domain.model.image.PropertyImage;
import vn.sunvibe.property.core.domain.model.ownership.OwnershipRelationType;
import vn.sunvibe.property.core.domain.model.ownership.OwnershipVerificationState;
import vn.sunvibe.property.core.domain.model.ownership.PropertyOwnership;
import vn.sunvibe.property.core.domain.model.ownership.PropertyOwnershipId;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.price.PropertyPrice;
import vn.sunvibe.property.core.domain.model.property.vo.AmenityTypeRef;
import vn.sunvibe.property.core.domain.model.property.vo.DocumentTypeRef;
import vn.sunvibe.property.core.domain.model.property.vo.Money;
import vn.sunvibe.property.core.domain.model.property.vo.PropertyId;
import vn.sunvibe.property.core.domain.model.property.vo.RuleCategoryRef;
import vn.sunvibe.property.core.domain.model.rule.PropertyRuleApply;
import vn.sunvibe.property.core.domain.model.rule.RuleCategory;
import vn.sunvibe.property.core.domain.model.unit.Unit;
import vn.sunvibe.property.core.domain.model.unit.UnitAvailabilityState;
import vn.sunvibe.property.core.domain.model.unit.UnitId;
import vn.sunvibe.property.core.domain.model.unit.UnitType;
import vn.sunvibe.property.core.infrastructure.persistence.entity.ProvinceEntity;
import vn.sunvibe.property.core.infrastructure.persistence.entity.WardEntity;
import vn.sunvibe.shared.testsupport.StoredColumns;

/**
 * The unit, the ownership, the child rows of a property and the catalogs, column by column (SV-280): each value is one
 * no other column has, so two columns swapped fail here, also when the way out and the way back swap the same two.
 * {@link PropertyEntityMapperTest}, {@link IntakeEntityMapperTest} and {@link LandlordPartyEntityMapperTest} hold the
 * other mappers.
 */
class EntityMapperColumnsTest {

    private static final PropertyId PROPERTY = PropertyId.of("property-1");

    @Test
    void unit_keepsEachColumn() {
        var mapper = new UnitEntityMapper();

        assertColumns(expected("id", "unit-1", "property_id", "property-1", "unit_code", "code-1",
                "unit_type", UnitType.DUPLEX, "location_label", "label-1", "bedrooms", 3, "bathrooms", 4,
                "area_sqm", 55.5, "availability_state", UnitAvailabilityState.BLOCKED, "created_at", at(1),
                "updated_at", at(2), "version", 7L),
                Unit.load(UnitId.of("unit-1"), PROPERTY, "code-1", UnitType.DUPLEX, 3, 4, 55.5,
                        UnitAvailabilityState.BLOCKED, at(1), at(2), 7L, "label-1"),
                mapper::toEntity, mapper::toDomain);
    }

    /** A user or a landlord record holds the property, never both, so the two columns need a row each. */
    @Test
    void ownership_ofAUserAndOfALandlordRecord_keepsEachColumn() {
        var mapper = new PropertyOwnershipEntityMapper();
        LocalDate from = LocalDate.of(2026, 11, 2);
        LocalDate to = LocalDate.of(2026, 12, 3);

        assertColumns(expected("id", "ownership-1", "property_id", "property-1", "user_id", "user-1",
                "relation_type", OwnershipRelationType.CO_OWNER, "verification_state", OwnershipVerificationState.REJECTED,
                "valid_from", from, "valid_to", to, "created_at", at(1)),
                PropertyOwnership.load(PropertyOwnershipId.of("ownership-1"), PROPERTY, "user-1", null,
                        OwnershipRelationType.CO_OWNER, OwnershipVerificationState.REJECTED, from, to, at(1)),
                mapper::toEntity, mapper::toDomain);
        assertColumns(expected("id", "ownership-1", "property_id", "property-1", "party_id", "party-1",
                "relation_type", OwnershipRelationType.CO_OWNER, "verification_state", OwnershipVerificationState.REJECTED,
                "valid_from", from, "valid_to", to, "created_at", at(1)),
                PropertyOwnership.load(PropertyOwnershipId.of("ownership-1"), PROPERTY, null, LandlordPartyId.of("party-1"),
                        OwnershipRelationType.CO_OWNER, OwnershipVerificationState.REJECTED, from, to, at(1)),
                mapper::toEntity, mapper::toDomain);
    }

    @Test
    void image_keepsEachColumn() {
        var mapper = new PropertyImageEntityMapper();

        assertColumns(expected("id", "image-1", "property_id", "property-1", "image_url", "url-1", "image_key", "key-1",
                "caption", "caption-1", "is_primary", true, "display_order", 3, "uploaded_at", localAt(1),
                "uploaded_by", "uploader-1"),
                PropertyImage.load("image-1", PROPERTY, "url-1", "key-1", "caption-1", true, 3, localAt(1), "uploader-1"),
                mapper::toEntity, mapper::toDomain);
    }

    @Test
    void amenity_keepsEachColumn() {
        var mapper = new PropertyAmenityEntityMapper();

        assertColumns(expected("id", "amenity-1", "property_id", "property-1", "amenity_type_id", 11,
                "amenity_name", "name-1", "category", "category-1", "description", "description-1", "is_included", true,
                "level_of_need", "level-1", "custom_note", "note-1", "created_at", localAt(1)),
                PropertyAmenityApply.load("amenity-1", PROPERTY,
                        AmenityTypeRef.of(11, "name-1", "category-1", "description-1"), true, "level-1", "note-1",
                        localAt(1)),
                mapper::toEntity, mapper::toDomain);
    }

    @Test
    void rule_keepsEachColumn() {
        var mapper = new PropertyRuleEntityMapper();

        assertColumns(expected("id", "rule-1", "property_id", "property-1", "rule_category_id", 11,
                "rule_name", "name-1", "description", "description-1", "category", "category-1", "severity", "HIGH",
                "is_mandatory", false, "custom_note", "note-1", "created_at", localAt(1)),
                PropertyRuleApply.load("rule-1", PROPERTY, RuleCategoryRef.stored(11, "name-1", "category-1",
                        "description-1", RuleCategory.RuleSeverity.MEDIUM), "HIGH", "note-1", false, localAt(1)),
                mapper::toEntity, mapper::toDomain);
    }

    @Test
    void document_keepsEachColumn() {
        var mapper = new PropertyDocumentEntityMapper();

        assertColumns(expected("id", "document-1", "property_id", "property-1", "document_type_id", 11,
                "document_name", "name-1", "document_type", "type-1", "file_path", "path-1", "file_key", "key-1",
                "issue_date", LocalDate.of(2026, 1, 5), "expiry_date", LocalDate.of(2027, 1, 5), "issuer", "issuer-1",
                "notes", "notes-1", "uploaded_at", localAt(1), "uploaded_by", "uploader-1"),
                PropertyDocument.load("document-1", PROPERTY, DocumentTypeRef.stored(11, "name-1", "type-1"), "path-1",
                        "key-1", LocalDate.of(2026, 1, 5), LocalDate.of(2027, 1, 5), "issuer-1", "notes-1", localAt(1),
                        "uploader-1"),
                mapper::toEntity, mapper::toDomain);
    }

    @Test
    void price_keepsEachColumn() {
        var mapper = new PropertyPriceEntityMapper();

        assertColumns(expected("id", "price-1", "property_id", "property-1", "monthly_price", new BigDecimal("9000000"),
                "deposit_price", new BigDecimal("18000000"), "effective_date", LocalDate.of(2026, 1, 5),
                "end_date", LocalDate.of(2027, 1, 5), "reason", "reason-1", "is_current", true),
                PropertyPrice.load("price-1", PROPERTY, Money.vnd(9_000_000L), Money.vnd(18_000_000L),
                        LocalDate.of(2026, 1, 5), LocalDate.of(2027, 1, 5), "reason-1", true),
                mapper::toEntity, mapper::toDomain);
    }

    @Test
    void amenityType_keepsEachColumn() {
        var mapper = new AmenityTypeEntityMapper();

        assertColumns(expected("id", 11, "amenity_name", "name-1", "category_id", 12, "category_name", "category-1",
                "description", "description-1", "is_standard", true, "level_of_need", "level-1",
                "estimated_price", new BigDecimal("500000"), "icon", "icon-1"),
                AmenityType.load(11, "name-1", 12, "category-1", "description-1", true, "level-1",
                        new BigDecimal("500000"), "icon-1"),
                mapper::toEntity, mapper::toDomain);
    }

    @Test
    void documentType_keepsEachColumn() {
        var mapper = new DocumentTypeEntityMapper();

        assertColumns(expected("id", 11, "type_name", "name-1", "description", "description-1", "requires_renewal", true,
                "renewal_frequency_days", 365, "is_archived", false, "icon", "icon-1"),
                DocumentType.load(11, "name-1", "description-1", true, 365, false, "icon-1"),
                mapper::toEntity, mapper::toDomain);
    }

    @Test
    void ruleCategory_keepsEachColumn() {
        var mapper = new RuleCategoryEntityMapper();

        assertColumns(expected("id", 11, "category_name", "name-1", "description", "description-1",
                "default_severity", "HIGH", "is_negotiable", true, "icon", "icon-1"),
                RuleCategory.load(11, "name-1", "description-1", RuleCategory.RuleSeverity.HIGH, true, "icon-1"),
                mapper::toEntity, mapper::toDomain);
    }

    /** Read only: migrations write the catalog. */
    @Test
    void province_readsEachColumnIntoItsOwnField() {
        ProvinceEntity row = ProvinceEntity.builder().code("48").name("province-1").build();
        assertEquals(expected("code", "48", "name", "province-1"), StoredColumns.of(row));

        Province province = new AdministrativeAreaEntityMapper().toDomain(row);

        assertEquals("48", province.getCode());
        assertEquals("province-1", province.getName());
    }

    /** Read only, like the province. */
    @Test
    void ward_readsEachColumnIntoItsOwnField() {
        WardEntity row = WardEntity.builder().code("20194").provinceCode("48").name("ward-1").type("COMMUNE").build();
        assertEquals(expected("code", "20194", "province_code", "48", "name", "ward-1", "type", "COMMUNE"),
                StoredColumns.of(row));

        Ward ward = new AdministrativeAreaEntityMapper().toDomain(row);

        assertEquals("20194", ward.getCode());
        assertEquals("48", ward.getProvinceCode());
        assertEquals("ward-1", ward.getName());
        assertEquals(WardType.COMMUNE, ward.getType());
    }

    /** What the row holds after the way out, and that reading it and writing it again changes no column. */
    private static <D, E> void assertColumns(Map<String, Object> columns, D stored, Function<D, E> toEntity,
                                             Function<E, D> toDomain) {
        E row = toEntity.apply(stored);

        assertEquals(columns, StoredColumns.of(row));
        assertEquals(columns, StoredColumns.of(toEntity.apply(toDomain.apply(row))));
    }

    private static Instant at(int minute) {
        return Instant.parse("2026-11-01T01:00:00Z").plusSeconds(60L * minute);
    }

    private static LocalDateTime localAt(int minute) {
        return LocalDateTime.of(2026, 11, 1, 8, 0).plusMinutes(minute);
    }
}
