package com.vetclinic.auth;

import com.vetclinic.auth.web.DevLoginController;
import com.vetclinic.auth.web.DevLoginService;
import com.vetclinic.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The demo runs in the docker profile and must not expose the development login:
 * the controller is not registered and SecurityConfig does not permit its URLs.
 */
@WebMvcTest(DevLoginController.class)
@ActiveProfiles("docker")
@Import(SecurityConfig.class)
class DevLoginDisabledInDockerProfileTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ApplicationContext context;
    @MockitoBean
    private UserRepository userRepository;

    @Test
    void devLoginBeansAreNotRegistered() {
        assertThat(context.getBeanNamesForType(DevLoginController.class)).isEmpty();
        assertThat(context.getBeanNamesForType(DevLoginService.class)).isEmpty();
    }

    @Test
    void devLoginUrlsRedirectAnonymousVisitorsToLogin() throws Exception {
        mockMvc.perform(get("/dev/login")).andExpect(status().isFound()).andExpect(redirectedUrl("/login"));
        mockMvc.perform(post("/dev/login/1").with(csrf())).andExpect(status().isFound())
                .andExpect(redirectedUrl("/login"));
    }
}
