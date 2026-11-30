package com.vetclinic.vaccination.web;

import com.vetclinic.auth.SecurityConfig;
import com.vetclinic.user.repository.UserRepository;
import com.vetclinic.vaccination.service.VaccineReminderJob;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(VaccineReminderController.class)
@Import(SecurityConfig.class)
class VaccineReminderControllerTest {

    @Autowired
    private MockMvc mockMvc;
    @MockitoBean
    private UserRepository userRepository;
    @MockitoBean
    private VaccineReminderJob reminderJob;

    @Test
    @WithMockUser(roles = "OWNER")
    void ownerGetsForbidden() throws Exception {
        mockMvc.perform(post("/vet/reminders/run").with(csrf())).andExpect(status().isForbidden());

        verifyNoInteractions(reminderJob);
    }

    @Test
    void anonymousIsRedirectedToLogin() throws Exception {
        mockMvc.perform(post("/vet/reminders/run").with(csrf()))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("/login"));

        verifyNoInteractions(reminderJob);
    }

    @Test
    @WithMockUser(roles = "VET")
    void requestWithoutCsrfTokenIsRejected() throws Exception {
        mockMvc.perform(post("/vet/reminders/run")).andExpect(status().isForbidden());

        verifyNoInteractions(reminderJob);
    }

    @Test
    @WithMockUser(roles = "VET")
    void vetRunsTheJobAndSeesHowManyRemindersWereSent() throws Exception {
        when(reminderJob.run()).thenReturn(new VaccineReminderJob.RunResult(3, 3));

        mockMvc.perform(post("/vet/reminders/run").with(csrf()))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("/vet"))
                .andExpect(flash().attribute("successMessage", "3 reminders are being sent"));

        verify(reminderJob).run();
    }
}
