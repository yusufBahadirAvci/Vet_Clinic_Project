package com.vetclinic.auth.web;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class VerifyFormTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @ParameterizedTest
    @ValueSource(strings = {"353621", "353621.", " 353621 ", "353 621", "353-621", "\t353621\n"})
    void copiedOrGroupedCodeBecomesTheSixDigits(String input) {
        VerifyForm form = form(input);

        assertThat(form.getCode()).isEqualTo("353621");
        assertThat(validator.validate(form)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "35362", "3536210", "abcdef", "35362."})
    void inputThatDoesNotLeaveExactlySixDigitsIsInvalid(String input) {
        assertThat(validator.validate(form(input))).isNotEmpty();
    }

    @Test
    void inputLongerThanTheLimitIsKeptAsTypedAndIsInvalid() {
        String input = "353621" + " ".repeat(VerifyForm.MAX_INPUT_LENGTH);
        VerifyForm form = form(input);

        assertThat(form.getCode()).isEqualTo(input);
        assertThat(validator.validate(form)).isNotEmpty();
    }

    @Test
    void nullStaysNull() {
        assertThat(form(null).getCode()).isNull();
    }

    private static VerifyForm form(String code) {
        VerifyForm form = new VerifyForm();
        form.setCode(code);
        return form;
    }
}
