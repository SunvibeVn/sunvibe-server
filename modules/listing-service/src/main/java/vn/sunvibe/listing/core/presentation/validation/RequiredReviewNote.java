package vn.sunvibe.listing.core.presentation.validation;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import vn.sunvibe.listing.core.domain.model.listing.ReviewNote;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A required note of a stop command (listing-publish US-8 AC-1, AC-3, AC-4; E06-S8 spec E06S8-D3; plan E06S8-P5): present
 * once normalized by {@link ReviewNote}'s rule, white space of every kind trimmed (ASCII spaces, line ends, no-break and
 * ideographic spaces), so a note that normalizes to none is the note's own entry, never a server error. A text above
 * {@link ReviewNote#EDGE_UNITS} UTF-16 units is present and left to the size and storable rules, never normalized (the
 * rule of the decision's {@code hasNote}). Answered with the request's shape, before the role check.
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = RequiredReviewNote.Validator.class)
public @interface RequiredReviewNote {

    String message() default "This value is not accepted.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    /** Bounds the text first, so a long text is never normalized, then asks whether anything is left. */
    class Validator implements ConstraintValidator<RequiredReviewNote, String> {

        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            return value != null && (value.length() > ReviewNote.EDGE_UNITS || ReviewNote.normalized(value) != null);
        }
    }
}
