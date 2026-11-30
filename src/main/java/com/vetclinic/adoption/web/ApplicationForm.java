package com.vetclinic.adoption.web;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Public application form. Contact rules (at least one, format, no duplicate) are in {@code AdoptionService}.
 * No toString on purpose: it would put contact details into logs.
 */
@Getter
@Setter
@NoArgsConstructor
public class ApplicationForm {

    public static final String CONSENT_REQUIRED = "Please accept the privacy notice to apply.";

    @NotBlank(message = "Please enter your full name.")
    @Size(max = 100, message = "The name can be at most 100 characters.")
    private String fullName;

    @Size(max = 254, message = "The e-mail address can be at most 254 characters.")
    private String email;

    @Size(max = 30, message = "The phone number can be at most 30 characters.")
    private String phone;

    @Size(max = 2000, message = "The message can be at most 2000 characters.")
    private String message;

    @AssertTrue(message = CONSENT_REQUIRED)
    private boolean kvkkConsent;
}
