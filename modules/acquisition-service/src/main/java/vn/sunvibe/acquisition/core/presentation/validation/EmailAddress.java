package vn.sunvibe.acquisition.core.presentation.validation;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import org.hibernate.validator.internal.constraintvalidators.AbstractEmailValidator;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A well-formed email address by the rule of {@code @Email} (acquisition-owner-intake spec 6.3). A text of more than
 * {@link #MAX_LENGTH} characters is left to the size rule beside it, and an address that cannot be converted to its
 * ASCII form is refused. Null and an empty text pass. The class behind {@code @Email} is internal to Hibernate
 * Validator: look at it again when that version changes.
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = EmailAddress.Validator.class)
public @interface EmailAddress {

    /** The longest address taken, in UTF-16 units. */
    int MAX_LENGTH = 254;

    String message() default "Email is not a valid email address.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    /** Bounds the text first, then asks the check behind {@code @Email}. */
    class Validator implements ConstraintValidator<EmailAddress, String> {

        private final AbstractEmailValidator<EmailAddress> format = new AbstractEmailValidator<>();

        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            if (value == null || value.length() > MAX_LENGTH) {
                return true;
            }
            try {
                return format.isValid(value, context);
            } catch (RuntimeException e) {
                // an address that cannot be converted is malformed
                return false;
            }
        }
    }
}
