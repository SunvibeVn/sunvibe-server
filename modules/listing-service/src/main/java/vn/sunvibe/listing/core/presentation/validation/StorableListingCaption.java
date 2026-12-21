package vn.sunvibe.listing.core.presentation.validation;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import vn.sunvibe.listing.core.domain.model.listing.RevisionContent;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A photo caption that can be stored (listing-publish BR-2, US-3 AC-2; E06-S11 spec 4.1): in its stored form (NFC, LF,
 * trimmed), at most 100 code points on one line, no control or format character. Answered with the request's shape,
 * before the role check; the bounds live in {@link RevisionContent} only, and the machine rules are the command's. Null
 * passes.
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = StorableListingCaption.Validator.class)
public @interface StorableListingCaption {

    String message() default "This value is not accepted.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    /** Checks the caption in the form the photo would store it. */
    class Validator implements ConstraintValidator<StorableListingCaption, String> {

        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            return value == null || RevisionContent.captionStorable(RevisionContent.normalized(value));
        }
    }
}
