package com.vetclinic.auth.web;

import jakarta.validation.constraints.Pattern;
import lombok.Getter;

@Getter
public class VerifyForm {

    /** Longer input is kept as typed (and fails the pattern) instead of being searched for digits. */
    static final int MAX_INPUT_LENGTH = 20;

    @Pattern(regexp = "\\d{6}", message = LoginController.INVALID_CODE_MESSAGE)
    private String code;

    /**
     * Keeps only the digits, so a code copied with the full stop after it ("353621.") or typed in groups
     * ("353 621") is accepted. The pattern above is checked on the cleaned value.
     */
    public void setCode(String code) {
        if (code == null || code.length() > MAX_INPUT_LENGTH) {
            this.code = code;
        } else {
            this.code = code.replaceAll("\\D", "");
        }
    }
}
