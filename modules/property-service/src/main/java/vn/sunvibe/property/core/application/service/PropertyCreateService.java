package vn.sunvibe.property.core.application.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import vn.sunvibe.property.core.application.command.PropertyCreateCommand;
import vn.sunvibe.property.core.domain.exception.PropertyAlreadyExistsException;
import vn.sunvibe.property.core.application.exception.PropertyServiceException;
import vn.sunvibe.property.core.domain.exception.PropertyValidationException;
import vn.sunvibe.property.core.application.shared.external.user.UserDirectoryPort;
import vn.sunvibe.property.core.application.usecase.PropertyCreateUseCase;
import vn.sunvibe.property.core.domain.model.property.Property;
import vn.sunvibe.property.core.domain.model.amenity.AmenityType;
import vn.sunvibe.property.core.domain.model.amenity.PropertyAmenityApply;
import vn.sunvibe.property.core.domain.model.image.PropertyImage;
import vn.sunvibe.property.core.domain.model.ownership.PropertyOwnership;
import vn.sunvibe.property.core.domain.model.rule.PropertyRuleApply;
import vn.sunvibe.property.core.domain.model.rule.RuleCategory;
import vn.sunvibe.property.core.domain.model.unit.Unit;
import vn.sunvibe.property.core.domain.model.property.vo.IntakePropertyCode;
import vn.sunvibe.property.core.domain.model.property.vo.Location;
import vn.sunvibe.property.core.domain.model.property.vo.Money;
import vn.sunvibe.property.core.domain.model.property.vo.PropertyCode;
import vn.sunvibe.property.core.domain.model.property.vo.PropertyId;
import vn.sunvibe.property.core.domain.exception.PropertyAmenityNotFoundException;
import vn.sunvibe.property.core.domain.exception.PropertyOwnerNotFoundException;
import vn.sunvibe.property.core.domain.exception.PropertyRuleNotFoundException;
import vn.sunvibe.property.core.domain.repository.AmenityTypeDomainRepository;
import vn.sunvibe.shared.exception.ApiErrorSupport;
import vn.sunvibe.shared.exception.ResourceNotFoundException;
import vn.sunvibe.shared.logging.CorrelationId;
import vn.sunvibe.property.core.domain.repository.PropertyDomainRepository;
import vn.sunvibe.property.core.domain.repository.PropertyOwnershipDomainRepository;
import vn.sunvibe.property.core.domain.repository.RuleCategoryDomainRepository;
import vn.sunvibe.property.core.domain.repository.UnitDomainRepository;
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
@Slf4j
@RequiredArgsConstructor
public class PropertyCreateService implements PropertyCreateUseCase {

    private final CommandTransaction commands;
    private final LockWaitPort lockWaits;
    private final PropertyDomainRepository propertyDomainRepository;
    private final RuleCategoryDomainRepository ruleCategoryDomainRepository;
    private final AmenityTypeDomainRepository amenityTypeDomainRepository;
    private final UserDirectoryPort userDirectoryPort;
    private final UnitDomainRepository unitDomainRepository;
    private final PropertyOwnershipDomainRepository propertyOwnershipDomainRepository;

    @Override
    public PropertyId execute(PropertyCreateCommand command) {
        if (command == null || !command.isValid()) {
            throw new PropertyServiceException("Command is null or missing required fields");
        }
        // Before the transaction begins, so that it is never later than the start CommandTransaction counts from
        long begun = System.nanoTime();
        return commands.run("property creation", () -> create(command, begun));
    }

    private PropertyId create(PropertyCreateCommand command, long begun) {
        try {
            String ownerId = checkedOwner(command.ownerId());

            PropertyCode propertyCode;
            try {
                propertyCode = PropertyCode.of(command.propertyCode());
            } catch (IllegalArgumentException e) {
                throw new PropertyValidationException(Property.FieldName.PROPERTY_CODE,
                        "Property code must follow the format XX-XXX-001.");
            }
            // property-create intake A-3: these prefixes belong to the intake's sequence
            if (IntakePropertyCode.isReserved(propertyCode.getValue())) {
                throw new PropertyValidationException(Property.FieldName.PROPERTY_CODE,
                        "This property code prefix is reserved.");
            }
            if (propertyDomainRepository.existsByCode(propertyCode)) {
                throw new PropertyAlreadyExistsException("Property code already exists.");
            }

            Property property = Property.create(
                    propertyCode,
                    command.title(),
                    command.description(),
                    Location.of(command.street(), command.ward(), command.district(),
                            command.city(), command.postalCode(), command.latitude(), command.longitude()),
                    command.propertyType(),
                    command.bedrooms(),
                    command.bathrooms(),
                    command.squareMeters(),
                    Money.vnd(command.monthlyPrice()),
                    Money.vnd(command.depositPrice()),
                    command.minRentMonths(),
                    ownerId,
                    command.createdBy()
            );

            applyRules(property, command.ruleCategories());
            applyAmenities(property, command.amenityTypes());
            addImages(property, command.images(), command.createdBy());

            propertyDomainRepository.save(property);
            // property-units BR-8, BR-10, BR-12: the canonical unit and the ownership of the named owner are
            // stored with the property, in the same transaction. Both refer to the property by id (foreign keys) and
            // Hibernate inserts in the order of the save calls, so the property goes first
            unitDomainRepository.save(Unit.createCanonical(property));
            propertyOwnershipDomainRepository.save(PropertyOwnership.createUnverifiedOwner(
                    property.getId(), ownerId, property.getCreatedAt().toLocalDate()));
            // Same transaction: if the grant fails, the property, its unit and its ownership are not stored either
            // (auth-roles BR-8). The owner is checked again there; one who became ineligible meanwhile rolls
            // everything back with 422
            lockWaits.boundWait();
            if (!userDirectoryPort.ensureOwnerRole(ownerId, command.actorUserId())) {
                throw new PropertyOwnerNotFoundException();
            }
            log.info("Property saved: id={}", property.getId());

            return property.getId();

        } catch (PropertyServiceException | PropertyAlreadyExistsException | PropertyValidationException
                | ResourceNotFoundException e) {
            log.warn("Validation error: {}", e.getClass().getSimpleName());
            throw e;
        } catch (Exception e) {
            if (e instanceof RuntimeException failure && outOfTime(failure, begun)) {
                // Not an unexpected error: the transaction answers it, and logs it without the request
                throw failure;
            }
            // The use case boundary: anything unexpected becomes one error. One that may quote the request goes no
            // further: when the rollback fails too, Spring logs the thrown error with all its causes
            if (ApiErrorSupport.anyInChain(e, PropertyCreateService::quotesRequestData)) {
                log.error("Unexpected error creating property: {} (causes={}, correlationId={})",
                        e.getClass().getName(), causeClasses(e), CorrelationId.current());
                throw new PropertyServiceException("Failed to create property");
            }
            log.error("Unexpected error creating property: {} (correlationId={})", e.getClass().getName(),
                    CorrelationId.current(), e);
            throw new PropertyServiceException("Failed to create property", e);
        }
    }

    private boolean outOfTime(RuntimeException failure, long begun) {
        return lockWaits.isWaitEnded(failure)
                || lockWaits.isBoundReached(failure, Duration.ofNanos(System.nanoTime() - begun));
    }

    /**
     * auth-roles BR-6, BR-7: every caller names the owner; the caller never becomes the owner by default.
     * The owner must be able to sign in and hold no staff/admin role, so a staff caller naming themselves fails too.
     */
    private String checkedOwner(String ownerId) {
        if (ownerId == null || ownerId.isBlank()) {
            throw new PropertyValidationException(Property.FieldName.OWNER_ID, "OwnerId is required.");
        }
        if (!userDirectoryPort.isEligibleOwner(ownerId)) {
            throw new PropertyOwnerNotFoundException();
        }
        return ownerId;
    }

    private void applyRules(Property property, List<Integer> ruleCategoryIds) {
        for (Integer id : ruleCategoryIds) {
            RuleCategory ruleCategory = ruleCategoryDomainRepository.findById(id)
                    .orElseThrow(() -> new PropertyRuleNotFoundException());
            property.applyRule(PropertyRuleApply.createDefault(property.getId(), ruleCategory));
        }
    }

    private void applyAmenities(Property property, List<Integer> amenityTypeIds) {
        for (Integer id : amenityTypeIds) {
            AmenityType amenityType = amenityTypeDomainRepository.findById(id)
                    .orElseThrow(() -> new PropertyAmenityNotFoundException("Amenity reference is invalid."));
            property.applyAmenity(PropertyAmenityApply.included(property.getId(), amenityType));
        }
    }

    private void addImages(Property property, List<PropertyCreateCommand.ImageData> images, String uploadedBy) {
        for (PropertyCreateCommand.ImageData data : images) {
            try {
                PropertyImage image = data.isPrimary()
                        ? PropertyImage.createPrimary(property.getId(), data.imageUrl(), data.imageKey(), data.caption(), uploadedBy)
                        : PropertyImage.create(property.getId(), data.imageUrl(), data.imageKey(), data.caption(), data.displayOrder(), uploadedBy);
                property.addImage(image);
            } catch (IllegalArgumentException e) {
                throw new PropertyValidationException(Property.FieldName.IMAGES, "Image URL cannot be blank.");
            }
        }
    }

    /**
     * Database, JSON and validation errors may quote request data in their message, such as the whole row of a refused
     * constraint, and a stack trace prints the messages of the whole chain. Same list as GlobalServerExceptionHandler.
     */
    private static boolean quotesRequestData(Throwable e) {
        return e instanceof DataAccessException || e instanceof SQLException || e instanceof JacksonException
                || e instanceof jakarta.validation.ValidationException;
    }

    /** The class names of the cause chain, outermost first, without any message. */
    private static String causeClasses(Throwable e) {
        return Stream.iterate(e.getCause(), Objects::nonNull, Throwable::getCause).limit(20)
                .map(cause -> cause.getClass().getName()).collect(Collectors.joining(" <- "));
    }
}
