package com.vetclinic.pet.web;

import com.vetclinic.common.PhotoUrls;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Bean Validation adapter for {@link PhotoUrls#isAllowed}; it has no URL rules of its own. Blank is valid. */
@Documented
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = AllowedPhotoUrl.Validator.class)
public @interface AllowedPhotoUrl {

    String MESSAGE = "Photo URL must start with https:// or /images/";

    String message() default MESSAGE;

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<AllowedPhotoUrl, String> {

        /** Trimmed first, because {@code PetService} stores the trimmed value. */
        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            return value == null || value.isBlank() || PhotoUrls.isAllowed(value.trim());
        }
    }
}
