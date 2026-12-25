package vn.sunvibe.property.core.application.service;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.application.command.PropertyCreateCommand;
import vn.sunvibe.property.core.application.exception.PropertyServiceException;
import vn.sunvibe.property.core.domain.exception.PropertyValidationException;
import vn.sunvibe.property.core.application.shared.external.user.OwnerAccountFacts;
import vn.sunvibe.property.core.application.shared.external.user.OwnerNotice;
import vn.sunvibe.property.core.application.shared.external.user.OwnerRoute;
import vn.sunvibe.property.core.application.shared.external.user.OwnerStandingFacts;
import vn.sunvibe.property.core.application.shared.external.user.PasswordCheck;
import vn.sunvibe.property.core.application.shared.external.user.UserDirectoryPort;
import vn.sunvibe.property.core.domain.exception.PropertyOwnerNotFoundException;
import vn.sunvibe.property.core.domain.model.property.Property;
import vn.sunvibe.property.core.domain.model.amenity.AmenityType;
import vn.sunvibe.property.core.domain.model.property.enums.PropertyType;
import vn.sunvibe.property.core.domain.model.ownership.OwnershipRelationType;
import vn.sunvibe.property.core.domain.model.ownership.OwnershipVerificationState;
import vn.sunvibe.property.core.domain.model.ownership.PropertyOwnership;
import vn.sunvibe.property.core.domain.model.rule.RuleCategory;
import vn.sunvibe.property.core.domain.model.unit.Unit;
import vn.sunvibe.property.core.domain.model.unit.UnitAvailabilityState;
import vn.sunvibe.property.core.domain.model.unit.UnitType;
import vn.sunvibe.property.core.domain.repository.AmenityTypeDomainRepository;
import vn.sunvibe.property.core.domain.repository.RuleCategoryDomainRepository;
import vn.sunvibe.property.core.domain.repository.UnitDomainRepository;
import vn.sunvibe.property.core.testsupport.InMemoryPropertyDomainRepository;
import vn.sunvibe.property.core.testsupport.InMemoryPropertyOwnershipDomainRepository;
import vn.sunvibe.property.core.testsupport.InMemoryUnitDomainRepository;
import vn.sunvibe.property.core.testsupport.NoLockWaits;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Owner on property create (auth-roles BR-6..BR-8): every caller names the owner, the caller never
 * becomes the owner, the owner must be eligible, and gets OWNER through the user directory.
 * <p>
 * property-units BR-8, BR-10 (W8-10, W8-11): a create also saves the canonical unit and an
 * unverified ownership for that owner; a create that fails the owner check saves neither. The in-memory fakes have
 * no transaction, so the rollback itself is proved on PostgreSQL (PropertyCreateRollbackPostgresTest).
 */
class PropertyCreateServiceOwnerTest {

    private static final String CALLER_ID = "01CALLER000000000000000000";
    private static final String OWNER_ID = "01OWNER0000000000000000000";
    private static final String CALLER_USERNAME = "0912345678";

    private final InMemoryPropertyDomainRepository properties = new InMemoryPropertyDomainRepository();
    private final InMemoryUnitDomainRepository units = new InMemoryUnitDomainRepository();
    private final InMemoryPropertyOwnershipDomainRepository ownerships =
            new InMemoryPropertyOwnershipDomainRepository();
    private final RecordingUserDirectory users = new RecordingUserDirectory(Set.of(OWNER_ID), true);
    private final PropertyCreateService service = new PropertyCreateService(
            NoLockWaits.transaction(), new NoLockWaits(), properties, new EmptyRuleCategories(), new EmptyAmenityTypes(), users, units, ownerships);

    /** auth-roles BR-6, BR-8 */
    @Test
    void execute_eligibleOwner_storesThatOwnerAndEnsuresTheOwnerRole() {
        service.execute(command(OWNER_ID));

        assertEquals(OWNER_ID, properties.saved().getFirst().getOwnerId());
        assertEquals(CALLER_USERNAME, properties.saved().getFirst().getCreatedBy());
        assertEquals(List.of("eligible?" + OWNER_ID, "ensureOwner:" + OWNER_ID + " by " + CALLER_ID), users.calls);
    }

    /**
     * auth-roles BR-7: an owner who became staff between the check and the grant -> 422 (the transaction rolls back).
     */
    @Test
    void execute_ownerIneligibleAtGrantTime_throwsOwnerNotFound() {
        PropertyCreateService racing = new PropertyCreateService(NoLockWaits.transaction(),
                new NoLockWaits(), properties, new EmptyRuleCategories(),
                new EmptyAmenityTypes(), new RecordingUserDirectory(Set.of(OWNER_ID), false), units, ownerships);

        assertThrows(PropertyOwnerNotFoundException.class, () -> racing.execute(command(OWNER_ID)));
    }

    /** property-create intake A-3: a client cannot take a code the intake draws from its sequence. */
    @Test
    void legacyCreate_a3Prefix_refused() {
        for (String code : List.of("SV-HOU-000001", "SV-BLD-000001", "SV-VIL-000001", "SV-HMS-000001", "SV-CDT-000001",
                "SV-APT-000001")) {
            PropertyValidationException e = assertThrows(PropertyValidationException.class,
                    () -> service.execute(command(code, OWNER_ID)));

            assertEquals("propertyCode", e.getFieldName());
        }
        assertTrue(properties.saved().isEmpty());
    }

    /** auth-roles BR-6, E-2 */
    @Test
    void execute_withoutOwnerId_rejectsOnOwnerIdField() {
        PropertyValidationException e = assertThrows(PropertyValidationException.class,
                () -> service.execute(command(null)));

        assertEquals("ownerId", e.getFieldName());
        assertTrue(users.calls.isEmpty());
        assertTrue(properties.saved().isEmpty());
    }

    /** auth-roles BR-6, E-2 */
    @Test
    void execute_blankOwnerId_rejectsOnOwnerIdField() {
        PropertyValidationException e = assertThrows(PropertyValidationException.class,
                () -> service.execute(command("  ")));

        assertEquals("ownerId", e.getFieldName());
        assertTrue(users.calls.isEmpty());
    }

    /**
     * auth-roles BR-7, E-3: unknown, inactive or staff owner; nothing stored, no role granted, id not in the message.
     */
    @Test
    void execute_ineligibleOwner_throwsOwnerNotFoundAndGrantsNothing() {
        String ineligible = "01STAFFORUNKNOWN0000000000";

        PropertyOwnerNotFoundException e = assertThrows(PropertyOwnerNotFoundException.class,
                () -> service.execute(command(ineligible)));

        assertEquals("Referenced owner was not found.", e.getMessage());
        assertEquals(List.of("eligible?" + ineligible), users.calls);
        assertTrue(properties.saved().isEmpty());
    }

    /** auth-roles BR-6: naming yourself is checked like anyone else (a staff caller is never eligible). */
    @Test
    void execute_callerNamesThemselves_isCheckedForEligibility() {
        assertThrows(PropertyOwnerNotFoundException.class, () -> service.execute(command(CALLER_ID)));
        assertTrue(properties.saved().isEmpty());
    }

    /**
     * W8-10, property-units BR-4, BR-5, BR-8: the canonical unit copies code, type, rooms and area, and starts
     * AVAILABLE.
     */
    @Test
    void execute_eligibleOwner_savesOneCanonicalUnitCopiedFromTheProperty() {
        service.execute(command(OWNER_ID));

        Property property = properties.saved().getFirst();
        assertEquals(1, units.saved().size());
        Unit unit = units.saved().getFirst();
        assertEquals(property.getId(), unit.getPropertyId());
        assertEquals("DA-APT-001", unit.getUnitCode());
        assertEquals(UnitType.STUDIO, unit.getUnitType());
        assertEquals(1, unit.getBedrooms());
        assertEquals(1, unit.getBathrooms());
        assertEquals(35.0, unit.getAreaSqm());
        assertEquals(UnitAvailabilityState.AVAILABLE, unit.getAvailabilityState());
    }

    /** W8-10, property-units BR-10: OWNER, UNVERIFIED, valid from the day the property was created, with no end. */
    @Test
    void execute_eligibleOwner_savesOneUnverifiedOwnershipForTheNamedOwner() {
        service.execute(command(OWNER_ID));

        Property property = properties.saved().getFirst();
        assertEquals(1, ownerships.saved().size());
        PropertyOwnership ownership = ownerships.saved().getFirst();
        assertEquals(property.getId(), ownership.getPropertyId());
        assertEquals(OWNER_ID, ownership.getUserId());
        assertEquals(OwnershipRelationType.OWNER, ownership.getRelationType());
        assertEquals(OwnershipVerificationState.UNVERIFIED, ownership.getVerificationState());
        assertEquals(property.getCreatedAt().toLocalDate(), ownership.getValidFrom());
        assertNull(ownership.getValidTo());
    }

    /** W8-11, property-units BR-12: a create refused at the owner check saves no unit and no ownership either. */
    @Test
    void execute_ineligibleOwner_savesNoUnitAndNoOwnership() {
        assertThrows(PropertyOwnerNotFoundException.class,
                () -> service.execute(command("01STAFFORUNKNOWN0000000000")));

        assertTrue(units.saved().isEmpty());
        assertTrue(ownerships.saved().isEmpty());
    }

    /**
     * property-units E-1: when the unit cannot be saved the create fails as a service error and no ownership is saved.
     */
    @Test
    void execute_unitSaveFails_throwsPropertyServiceException() {
        UnitDomainRepository failingUnits = unit -> {
            throw new RuntimeException("unit table unavailable");
        };
        PropertyCreateService failing = new PropertyCreateService(NoLockWaits.transaction(),
                new NoLockWaits(), properties, new EmptyRuleCategories(),
                new EmptyAmenityTypes(), users, failingUnits, ownerships);

        assertThrows(PropertyServiceException.class, () -> failing.execute(command(OWNER_ID)));

        assertTrue(ownerships.saved().isEmpty());
    }

    /** The cause stays for the log; the message of the wrapped error never copies it (clean-up spec S-8). */
    @Test
    void execute_unitSaveFails_keepsTheCauseOutOfTheMessage() {
        RuntimeException cause = new RuntimeException("unit table unavailable");
        UnitDomainRepository failingUnits = unit -> {
            throw cause;
        };
        PropertyCreateService failing = new PropertyCreateService(NoLockWaits.transaction(),
                new NoLockWaits(), properties, new EmptyRuleCategories(),
                new EmptyAmenityTypes(), users, failingUnits, ownerships);

        PropertyServiceException error = assertThrows(PropertyServiceException.class,
                () -> failing.execute(command(OWNER_ID)));

        assertEquals("Failed to create property", error.getMessage());
        assertSame(cause, error.getCause());
    }

    private static PropertyCreateCommand command(String ownerId) {
        return command("DA-APT-001", ownerId);
    }

    private static PropertyCreateCommand command(String propertyCode, String ownerId) {
        return new PropertyCreateCommand(
                propertyCode, "Title", "Description",
                "1 Bach Dang", "Thach Thang", "Hai Chau", null, null, null, null,
                PropertyType.STUDIO, 1, 1, 35.0,
                new BigDecimal("5000000"), new BigDecimal("5000000"), 6,
                ownerId, CALLER_ID, CALLER_USERNAME,
                List.of(), List.of(), List.of());
    }

    /** Knows a fixed set of eligible owners and records every call. */
    private static final class RecordingUserDirectory implements UserDirectoryPort {
        private final Set<String> eligibleOwners;
        private final boolean stillEligibleAtGrant;
        private final List<String> calls = new ArrayList<>();

        private RecordingUserDirectory(Set<String> eligibleOwners, boolean stillEligibleAtGrant) {
            this.eligibleOwners = eligibleOwners;
            this.stillEligibleAtGrant = stillEligibleAtGrant;
        }

        @Override
        public boolean isEligibleOwner(String userId) {
            calls.add("eligible?" + userId);
            return eligibleOwners.contains(userId);
        }

        @Override
        public boolean ensureOwnerRole(String ownerUserId, String actorUserId) {
            calls.add("ensureOwner:" + ownerUserId + " by " + actorUserId);
            return stillEligibleAtGrant;
        }

        @Override
        public OwnerRoute lookupConfirmable(String email) {
            throw new UnsupportedOperationException();
        }

        @Override
        public OwnerAccountFacts accountContext(String userId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public OwnerStandingFacts ownerStanding(String userId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void notifyOwner(String userId, OwnerNotice notice) {
            throw new UnsupportedOperationException();
        }

        @Override
        public PasswordCheck checkPassword(String userId, String password) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class EmptyRuleCategories implements RuleCategoryDomainRepository {
        @Override
        public Optional<RuleCategory> findById(Integer id) {
            return Optional.empty();
        }

        @Override
        public List<RuleCategory> findAll() {
            return List.of();
        }
    }

    private static final class EmptyAmenityTypes implements AmenityTypeDomainRepository {
        @Override
        public Optional<AmenityType> findById(Integer id) {
            return Optional.empty();
        }

        @Override
        public List<AmenityType> findAll() {
            return List.of();
        }
    }
}
