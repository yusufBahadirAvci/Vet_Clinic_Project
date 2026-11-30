package com.vetclinic.vaccination.web;

import com.vetclinic.auth.SecurityConfig;
import com.vetclinic.common.exception.FieldValidationException;
import com.vetclinic.common.exception.NotFoundException;
import com.vetclinic.user.repository.UserRepository;
import com.vetclinic.vaccination.service.VaccineService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(VaccineController.class)
@Import(SecurityConfig.class)
@WithMockUser(roles = "VET")
class VaccineControllerTest {

    @Autowired
    private MockMvc mockMvc;
    @MockitoBean
    private UserRepository userRepository;
    @MockitoBean
    private VaccineService vaccineService;

    @Test
    void listShowsSpeciesAndInterval() throws Exception {
        when(vaccineService.list()).thenReturn(List.of(
                new VaccineListItem(1L, "Rabies", "All", 365, null),
                new VaccineListItem(2L, "One Shot", "Dog", null, "Once")));

        mockMvc.perform(get("/vet/vaccines"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("365 days")))
                .andExpect(content().string(containsString("Single dose")))
                .andExpect(content().string(containsString("/vet/vaccines/2/edit")));
    }

    @Test
    void newFormOffersAllSpecies() throws Exception {
        mockMvc.perform(get("/vet/vaccines/new"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<option value=\"\">All</option>")))
                .andExpect(content().string(containsString("Rabbit")));
    }

    @Test
    void blankSpeciesAndIntervalAreBoundAsNull() throws Exception {
        mockMvc.perform(post("/vet/vaccines/new").with(csrf())
                        .param("name", "One Shot").param("targetSpecies", "").param("repeatIntervalDays", ""))
                .andExpect(redirectedUrl("/vet/vaccines"))
                .andExpect(flash().attribute("successMessage", "Vaccine added."));
        verify(vaccineService).create(argThat(f -> f.getTargetSpecies() == null && f.getRepeatIntervalDays() == null));
    }

    @Test
    void duplicateNameIsShownOnTheNameField() throws Exception {
        FieldValidationException taken =
                new FieldValidationException("name", "A vaccine with this name already exists.");
        when(vaccineService.create(any())).thenThrow(taken);
        doThrow(taken).when(vaccineService).update(eq(1L), any());

        for (String url : List.of("/vet/vaccines/new", "/vet/vaccines/1/edit")) {
            mockMvc.perform(post(url).with(csrf()).param("name", "Rabies"))
                    .andExpect(status().isOk())
                    .andExpect(model().attributeHasFieldErrors("vaccineForm", "name"))
                    .andExpect(content().string(containsString("A vaccine with this name already exists.")));
        }
    }

    @Test
    void invalidInputIsAFieldError() throws Exception {
        mockMvc.perform(post("/vet/vaccines/new").with(csrf()).param("name", " ").param("repeatIntervalDays", "0"))
                .andExpect(model().attributeHasFieldErrors("vaccineForm", "name", "repeatIntervalDays"));
        mockMvc.perform(post("/vet/vaccines/new").with(csrf()).param("name", "X").param("repeatIntervalDays", "abc"))
                .andExpect(content().string(containsString("Please enter a whole number.")));
        verify(vaccineService, never()).create(any());
    }

    @Test
    void invalidIdsShowThe404Page() throws Exception {
        when(vaccineService.getForm(99L)).thenThrow(new NotFoundException("Vaccine not found: 99"));
        doThrow(new NotFoundException("Vaccine not found: 99")).when(vaccineService).update(eq(99L), any());

        mockMvc.perform(get("/vet/vaccines/99/edit")).andExpect(status().isNotFound());
        mockMvc.perform(get("/vet/vaccines/abc/edit")).andExpect(status().isNotFound());
        mockMvc.perform(post("/vet/vaccines/99/edit").with(csrf()).param("name", "X"))
                .andExpect(status().isNotFound());
    }

    @Test
    @WithMockUser(roles = "OWNER")
    void ownerRoleIsForbidden() throws Exception {
        mockMvc.perform(get("/vet/vaccines")).andExpect(status().isForbidden());
        mockMvc.perform(post("/vet/vaccines/new").with(csrf()).param("name", "X")).andExpect(status().isForbidden());
        verify(vaccineService, never()).create(any());
    }
}
