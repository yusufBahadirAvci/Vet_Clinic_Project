package com.vetclinic.vaccination.web;

import com.vetclinic.auth.SecurityConfig;
import com.vetclinic.common.exception.FieldValidationException;
import com.vetclinic.common.exception.NotFoundException;
import com.vetclinic.pet.service.PetService;
import com.vetclinic.pet.web.PetDetails;
import com.vetclinic.user.repository.UserRepository;
import com.vetclinic.vaccination.VaccinationStatus;
import com.vetclinic.vaccination.service.VaccinationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(VaccinationController.class)
@Import(SecurityConfig.class)
@WithMockUser(roles = "VET")
class VaccinationControllerTest {

    private static final LocalDate GIVEN = LocalDate.of(2026, 10, 1);

    @Autowired
    private MockMvc mockMvc;
    @MockitoBean
    private UserRepository userRepository;
    @MockitoBean
    private VaccinationService vaccinationService;
    @MockitoBean
    private PetService petService;

    @BeforeEach
    void setUp() {
        List<VaccineOption> options = List.of(new VaccineOption(10L, "Rabies", 365));
        when(petService.getDetails(1L)).thenReturn(new PetDetails(1L, "Max", "Dog", null, "Male",
                LocalDate.of(2022, 5, 1), "4 years", null, null, false, null, null, null, null, null, null));
        when(vaccinationService.getPetVaccinations(1L)).thenReturn(new PetVaccinations(List.of(), options));
        when(vaccinationService.getDetails(5L)).thenReturn(new VaccinationDetails(5L, 1L, "Max", "Rabies", GIVEN,
                GIVEN.plusYears(1), "Dr. Vet", "LOT-1"));
        when(vaccinationService.optionsForEdit(5L)).thenReturn(options);
    }

    @Test
    void addRedirectsToThePet() throws Exception {
        mockMvc.perform(post("/vet/pets/1/vaccinations").with(csrf())
                        .param("vaccineId", "10").param("administeredAt", "2026-10-01").param("nextDueDate", ""))
                .andExpect(redirectedUrl("/vet/pets/1"));
        verify(vaccinationService).create(eq(1L), any());
    }

    @Test
    void serviceErrorShowsThePetPageAgainWithTheInput() throws Exception {
        when(vaccinationService.create(eq(1L), any())).thenThrow(
                new FieldValidationException("nextDueDate", "The next due date cannot be before the date given."));

        mockMvc.perform(post("/vet/pets/1/vaccinations").with(csrf())
                        .param("vaccineId", "10").param("administeredAt", "2026-10-01")
                        .param("nextDueDate", "2026-09-01").param("lotNumber", "LOT-9"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("vaccinationForm", "nextDueDate"))
                .andExpect(content().string(containsString("The next due date cannot be before the date given.")))
                .andExpect(content().string(containsString("value=\"2026-09-01\"")))
                .andExpect(content().string(containsString("LOT-9")))
                .andExpect(content().string(containsString("data-repeat-days=\"365\"")));
    }

    @Test
    void missingAndInvalidInputIsAFieldError() throws Exception {
        mockMvc.perform(post("/vet/pets/1/vaccinations").with(csrf())
                        .param("vaccineId", "").param("administeredAt", "x").param("lotNumber", "L".repeat(41)))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("vaccinationForm", "vaccineId", "administeredAt",
                        "lotNumber"));
        verify(vaccinationService, never()).create(any(), any());
    }

    @Test
    void editShowsTheFormAndRedirectsAfterSaving() throws Exception {
        VaccinationForm form = new VaccinationForm();
        form.setVaccineId(10L);
        form.setAdministeredAt(GIVEN);
        when(vaccinationService.getForm(5L)).thenReturn(form);
        when(vaccinationService.update(eq(5L), any())).thenReturn(1L);

        mockMvc.perform(get("/vet/vaccinations/5/edit"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("value=\"2026-10-01\"")));
        mockMvc.perform(post("/vet/vaccinations/5/edit").with(csrf())
                        .param("vaccineId", "10").param("administeredAt", "2026-10-01"))
                .andExpect(redirectedUrl("/vet/pets/1"));
        mockMvc.perform(post("/vet/vaccinations/5/edit").with(csrf()).param("vaccineId", "10"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("vaccinationForm", "administeredAt"));
    }

    @Test
    void deleteAsksFirstAndOnlyPostDeletes() throws Exception {
        when(vaccinationService.delete(5L)).thenReturn(1L);

        mockMvc.perform(get("/vet/vaccinations/5/delete"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Do you want to delete this record?")));
        mockMvc.perform(post("/vet/vaccinations/5/delete")).andExpect(status().isForbidden());   // no CSRF token
        verify(vaccinationService, never()).delete(anyLong());

        mockMvc.perform(post("/vet/vaccinations/5/delete").with(csrf())).andExpect(redirectedUrl("/vet/pets/1"));
        verify(vaccinationService).delete(5L);
    }

    @Test
    void upcomingShowsFullContactAndPetsWithoutOwner() throws Exception {
        when(vaccinationService.listUpcoming()).thenReturn(List.of(
                new UpcomingVaccination(1L, "Max", 3L, "Ayşe Demir", "ayse@example.com", "+905321234567", "Rabies",
                        GIVEN, VaccinationStatus.OVERDUE),
                new UpcomingVaccination(2L, "Buddy", null, null, null, null, "Rabies", GIVEN.plusDays(40),
                        VaccinationStatus.DUE_SOON)));

        mockMvc.perform(get("/vet/vaccinations/upcoming"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("ayse@example.com")))
                .andExpect(content().string(containsString("+905321234567")))
                .andExpect(content().string(containsString("Overdue")))
                .andExpect(content().string(containsString("No owner")));
    }

    @Test
    void invalidIdsShowThe404Page() throws Exception {
        NotFoundException notFound = new NotFoundException("not found");
        when(petService.getDetails(99L)).thenThrow(notFound);
        when(vaccinationService.create(eq(99L), any())).thenThrow(notFound);
        when(vaccinationService.getForm(99L)).thenThrow(notFound);
        when(vaccinationService.getDetails(99L)).thenThrow(notFound);
        when(vaccinationService.update(eq(99L), any())).thenThrow(notFound);
        when(vaccinationService.delete(99L)).thenThrow(notFound);

        for (String id : List.of("99", "abc", "9999999999999999999")) {
            mockMvc.perform(get("/vet/vaccinations/" + id + "/edit")).andExpect(status().isNotFound());
            mockMvc.perform(get("/vet/vaccinations/" + id + "/delete")).andExpect(status().isNotFound());
            mockMvc.perform(post("/vet/vaccinations/" + id + "/delete").with(csrf())).andExpect(status().isNotFound());
            for (String url : List.of("/vet/vaccinations/" + id + "/edit", "/vet/pets/" + id + "/vaccinations")) {
                mockMvc.perform(post(url).with(csrf()).param("vaccineId", "10").param("administeredAt", "2026-10-01"))
                        .andExpect(status().isNotFound());
                mockMvc.perform(post(url).with(csrf())).andExpect(status().isNotFound());   // invalid form
            }
        }
    }

    @Test
    @WithMockUser(roles = "OWNER")
    void ownerRoleIsForbidden() throws Exception {
        mockMvc.perform(get("/vet/vaccinations/upcoming")).andExpect(status().isForbidden());
        mockMvc.perform(get("/vet/vaccinations/5/edit")).andExpect(status().isForbidden());
        mockMvc.perform(post("/vet/pets/1/vaccinations").with(csrf())).andExpect(status().isForbidden());
        mockMvc.perform(post("/vet/vaccinations/5/delete").with(csrf())).andExpect(status().isForbidden());
        verify(vaccinationService, never()).delete(anyLong());
    }
}
