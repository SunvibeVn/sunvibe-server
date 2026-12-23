package vn.sunvibe.listing.core.presentation.validation;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Photo ids of the right form, none missing and none twice (listing-publish E06-S13 spec 4.1): one entry on the list's
 * own name, whichever element breaks it. A null list passes.
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = DistinctPhotoIds.Validator.class)
public @interface DistinctPhotoIds {

    String message() default "This value is not accepted.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    /** Checks the elements; the list's size has its own constraint. */
    class Validator implements ConstraintValidator<DistinctPhotoIds, List<String>> {

        private static final Pattern ID = Pattern.compile("[0-9A-Z]{26}");

        @Override
        public boolean isValid(List<String> value, ConstraintValidatorContext context) {
            if (value == null) {
                return true;
            }
            Set<String> seen = new HashSet<>();
            return value.stream().allMatch(id -> id != null && ID.matcher(id).matches() && seen.add(id));
        }
    }
}
