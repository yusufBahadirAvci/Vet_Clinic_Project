package com.vetclinic.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.vetclinic.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.userdetails.UserDetailsService;

/**
 * Login works only with a one-time code. Spring Boot must not create its default in-memory user
 * (which would also print "Using generated security password" at start-up).
 */
class NoDefaultUserIT extends AbstractIntegrationTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void noUserDetailsServiceIsCreated() {
        assertThat(context.getBeanNamesForType(UserDetailsService.class)).isEmpty();
    }
}
