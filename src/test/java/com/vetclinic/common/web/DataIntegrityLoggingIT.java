package com.vetclinic.common.web;

import com.vetclinic.AbstractIntegrationTest;
import com.vetclinic.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import static com.vetclinic.support.TestData.owner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A unique-key violation must not put the rejected e-mail address into the log (CLAUDE.md rule 10). */
@ExtendWith(OutputCaptureExtension.class)
class DataIntegrityLoggingIT extends AbstractIntegrationTest {

    private static final String EMAIL = "duplicate-leak@logging.test";

    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM users WHERE email = ?", EMAIL);
    }

    @Test
    void databaseDetailWithTheEmailAddressIsNotLogged(CapturedOutput output) {
        userRepository.saveAndFlush(owner("First", EMAIL));

        assertThatThrownBy(() -> userRepository.saveAndFlush(owner("Second", EMAIL)))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(output.getAll()).doesNotContain(EMAIL);
    }
}
