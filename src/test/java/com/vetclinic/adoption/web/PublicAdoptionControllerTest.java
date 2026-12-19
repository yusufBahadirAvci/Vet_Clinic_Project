package com.vetclinic.adoption.web;

import com.vetclinic.adoption.domain.AdoptionRuleException;
import com.vetclinic.adoption.domain.ListingStatus;
import com.vetclinic.adoption.service.AdoptionService;
import com.vetclinic.adoption.service.PublicAdoptionService;
import com.vetclinic.auth.SecurityConfig;
import com.vetclinic.common.exception.FieldValidationException;
import com.vetclinic.common.exception.NotFoundException;
import com.vetclinic.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** All requests are anonymous. */
@WebMvcTest(PublicAdoptionController.class)
@Import(SecurityConfig.class)
class PublicAdoptionControllerTest {

    @Autowired
    private MockMvc mockMvc;
    @MockitoBean
    private UserRepository userRepository;
    @MockitoBean
    private PublicAdoptionService publicAdoptionService;
    @MockitoBean
    private AdoptionService adoptionService;

    @Test
    void listShowsCardsAndTheReservedBadge() throws Exception {
        when(publicAdoptionService.search(any())).thenReturn(List.of(card(7L, false), card(8L, true)));

        mockMvc.perform(get("/adoptions"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/adoptions/7")))
                .andExpect(content().string(containsString("/adoptions/8")))
                .andExpect(content().string(containsString("Interview in progress")));
    }

    @Test
    void emptyListShowsAMessage() throws Exception {
        mockMvc.perform(get("/adoptions")).andExpect(content().string(containsString("No pets found")));
    }

    @Test
    void invalidFilterValuesCountAsAll() throws Exception {
        mockMvc.perform(get("/adoptions").param("species", "DRAGON").param("age", "x").param("gender", "MALE"))
                .andExpect(status().isOk());
        verify(publicAdoptionService).search(argThat(f -> f.getSpecies() == null && f.getAge() == null
                && f.getGender() != null));
    }

    @Test
    void draftListingIsNotFound() throws Exception {
        when(publicAdoptionService.getDetails(7L)).thenThrow(new NotFoundException("Listing not found: 7"));
        doThrow(new NotFoundException("Listing not found: 7")).when(adoptionService).apply(eq(7L), any());

        mockMvc.perform(get("/adoptions/7")).andExpect(status().isNotFound());
        mockMvc.perform(validApplication()).andExpect(status().isNotFound());
        mockMvc.perform(post("/adoptions/7/apply").with(csrf())).andExpect(status().isNotFound());
        mockMvc.perform(get("/adoptions/abc")).andExpect(status().isNotFound());
    }

    @ParameterizedTest
    @CsvSource({"ACTIVE, Send application", "RESERVED, Interview in progress", "ADOPTED, This friend has found a home"})
    void detailDependsOnTheStatus(ListingStatus status, String text) throws Exception {
        when(publicAdoptionService.getDetails(7L)).thenReturn(details(status));

        String html = mockMvc.perform(get("/adoptions/7"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(text)))
                .andReturn().getResponse().getContentAsString();
        org.assertj.core.api.Assertions.assertThat(html.contains("/adoptions/7/apply"))
                .isEqualTo(status == ListingStatus.ACTIVE);
    }

    @Test
    void formLinksToThePrivacyNoticeAndHasTheCsrfToken() throws Exception {
        when(publicAdoptionService.getDetails(7L)).thenReturn(details(ListingStatus.ACTIVE));

        mockMvc.perform(get("/adoptions/7"))
                .andExpect(content().string(containsString("href=\"/privacy\" target=\"_blank\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")));
    }

    @Test
    void validApplicationRedirectsToTheReceivedPage() throws Exception {
        mockMvc.perform(validApplication()).andExpect(redirectedUrl("/adoptions/application-received"));
        verify(adoptionService).apply(eq(7L), any());
        mockMvc.perform(get("/adoptions/application-received"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("We have received your application")));
    }

    @Test
    void applyNeedsTheCsrfToken() throws Exception {
        mockMvc.perform(post("/adoptions/7/apply").param("fullName", "Kerem")).andExpect(status().isForbidden());
        verifyNoInteractions(adoptionService);
    }

    @Test
    void missingNameAndConsentAreFieldErrors() throws Exception {
        when(publicAdoptionService.getDetails(7L)).thenReturn(details(ListingStatus.ACTIVE));

        mockMvc.perform(post("/adoptions/7/apply").with(csrf()).param("email", "kerem@example.com"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("applicationForm", "fullName", "kvkkConsent"))
                .andExpect(content().string(containsString(ApplicationForm.CONSENT_REQUIRED)));
        verify(adoptionService, never()).apply(any(), any());
    }

    @Test
    void duplicateIsShownOnTheField() throws Exception {
        when(publicAdoptionService.getDetails(7L)).thenReturn(details(ListingStatus.ACTIVE));
        doThrow(new FieldValidationException("email", "Already pending.")).when(adoptionService).apply(eq(7L), any());

        mockMvc.perform(validApplication())
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("applicationForm", "email"))
                .andExpect(content().string(containsString("Already pending.")));
    }

    @Test
    void listingThatDoesNotAcceptApplicationsShowsTheError() throws Exception {
        doThrow(new AdoptionRuleException("Not accepting.")).when(adoptionService).apply(eq(7L), any());

        mockMvc.perform(validApplication())
                .andExpect(redirectedUrl("/adoptions/7"))
                .andExpect(flash().attribute("errorMessage", "Not accepting."));
    }

    @Test
    void disallowedPhotoUrlIsNotRendered() throws Exception {
        when(publicAdoptionService.search(any())).thenReturn(List.of(new ListingCard(7L, "T", "Buddy", "Dog", null,
                "2 years", "Male", "http://tracker.example/x.png", false)));

        mockMvc.perform(get("/adoptions")).andExpect(content().string(not(containsString("tracker.example"))));
    }

    private static MockHttpServletRequestBuilder validApplication() {
        return post("/adoptions/7/apply").with(csrf()).param("fullName", "Kerem").param("email", "kerem@example.com")
                .param("kvkkConsent", "true");
    }

    private static ListingCard card(Long id, boolean reserved) {
        return new ListingCard(id, "Title " + id, "Buddy", "Dog", null, "2 years", "Male", null, reserved);
    }

    private static PublicListingDetails details(ListingStatus status) {
        return new PublicListingDetails(7L, "Title", "Text", status, "Buddy", "Dog", null, "2 years", "Male", true,
                null, status == ListingStatus.ACTIVE);
    }
}
