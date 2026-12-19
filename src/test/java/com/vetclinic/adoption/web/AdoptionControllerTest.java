package com.vetclinic.adoption.web;

import com.vetclinic.adoption.domain.AdoptionListing;
import com.vetclinic.adoption.domain.AdoptionRuleException;
import com.vetclinic.adoption.domain.ApplicationStatus;
import com.vetclinic.adoption.domain.ListingAction;
import com.vetclinic.adoption.domain.ListingStatus;
import com.vetclinic.adoption.service.AdoptionService;
import com.vetclinic.adoption.service.ApprovalResult;
import com.vetclinic.auth.SecurityConfig;
import com.vetclinic.common.exception.NotFoundException;
import com.vetclinic.common.web.EnumLabels;
import com.vetclinic.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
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

@WebMvcTest(AdoptionController.class)
@Import(SecurityConfig.class)
@WithMockUser(roles = "VET")
class AdoptionControllerTest {

    @Autowired
    private MockMvc mockMvc;
    @MockitoBean
    private UserRepository userRepository;
    @MockitoBean
    private AdoptionService adoptionService;

    @Test
    @WithMockUser(roles = "OWNER")
    void ownerRoleIsForbidden() throws Exception {
        mockMvc.perform(get("/vet/adoptions")).andExpect(status().isForbidden());
        mockMvc.perform(get("/vet/adoptions/7")).andExpect(status().isForbidden());
        mockMvc.perform(post("/vet/adoptions/7/publish").with(csrf())).andExpect(status().isForbidden());
        verifyNoInteractions(adoptionService);
    }

    @Test
    @WithAnonymousUser
    void anonymousIsRedirectedToLogin() throws Exception {
        mockMvc.perform(get("/vet/adoptions")).andExpect(redirectedUrl("/login"));
    }

    @Test
    void listIsFilteredByStatusAndShowsThePendingCount() throws Exception {
        when(adoptionService.list(ListingStatus.ACTIVE)).thenReturn(List.of(new ListingListItem(7L, "Buddy's listing",
                1L, "Buddy", "Dog", ListingStatus.ACTIVE, "Active", 42, LocalDate.of(2026, 11, 30))));

        mockMvc.perform(get("/vet/adoptions").param("status", "ACTIVE"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/vet/adoptions/7")))
                .andExpect(content().string(containsString(">42<")))
                .andExpect(content().string(containsString("text-bg-success")));
        mockMvc.perform(get("/vet/adoptions").param("status", "")).andExpect(status().isOk());
        verify(adoptionService).list(null);
    }

    @ParameterizedTest
    @EnumSource(ListingStatus.class)
    void detailShowsOnlyTheValidTransitionButtons(ListingStatus status) throws Exception {
        List<ListingAction> allowed = allowedIn(status);
        boolean editable = status != ListingStatus.ADOPTED && status != ListingStatus.CLOSED;
        when(adoptionService.getDetails(7L)).thenReturn(details(status, editable));

        String html = mockMvc.perform(get("/vet/adoptions/7")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        for (ListingAction action : ListingAction.values()) {
            String formAction = "action=\"/vet/adoptions/7/" + action.path() + "\"";
            assertThat(html.contains(formAction)).as(status + " " + action).isEqualTo(allowed.contains(action));
        }
        assertThat(html).doesNotContain("/vet/adoptions/7/complete");
        assertThat(html.contains("/vet/adoptions/7/edit")).isEqualTo(editable);
        assertThat(html).contains("Kerem", "kerem@example.com", "Pending");
    }

    @Test
    void transitionRedirectsWithAMessage() throws Exception {
        when(adoptionService.transition(7L, ListingAction.PUBLISH)).thenReturn(ListingStatus.ACTIVE);

        mockMvc.perform(post("/vet/adoptions/7/publish").with(csrf()))
                .andExpect(redirectedUrl("/vet/adoptions/7"))
                .andExpect(flash().attribute("successMessage", "Listing status changed to Active."));
    }

    @Test
    void forcedInvalidTransitionShowsTheError() throws Exception {
        when(adoptionService.transition(7L, ListingAction.PUBLISH))
                .thenThrow(new AdoptionRuleException("A listing with status Adopted cannot be published."));

        mockMvc.perform(post("/vet/adoptions/7/publish").with(csrf()))
                .andExpect(redirectedUrl("/vet/adoptions/7"))
                .andExpect(flash().attribute("errorMessage", "A listing with status Adopted cannot be published."));
    }

    @Test
    void completeAndUnknownActionsAreNotFound() throws Exception {
        mockMvc.perform(post("/vet/adoptions/7/complete").with(csrf())).andExpect(status().isNotFound());
        mockMvc.perform(post("/vet/adoptions/7/hack").with(csrf())).andExpect(status().isNotFound());
        verify(adoptionService, never()).transition(any(), any());
    }

    @Test
    void transitionNeedsTheCsrfToken() throws Exception {
        mockMvc.perform(post("/vet/adoptions/7/publish")).andExpect(status().isForbidden());
        verifyNoInteractions(adoptionService);
    }

    @Test
    void createFormAndCreate() throws Exception {
        when(adoptionService.requireListablePetName(1L)).thenReturn("Buddy");
        when(adoptionService.create(eq(1L), any())).thenReturn(7L);

        mockMvc.perform(get("/vet/adoptions/new").param("petId", "1"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Create adoption listing for Buddy")));
        mockMvc.perform(post("/vet/adoptions/new").param("petId", "1").with(csrf())
                        .param("title", "T").param("description", "D"))
                .andExpect(redirectedUrl("/vet/adoptions/7"));
    }

    @Test
    void petThatCannotBeListedSendsTheVetBackToThePet() throws Exception {
        when(adoptionService.requireListablePetName(1L)).thenThrow(new AdoptionRuleException("No."));
        when(adoptionService.create(eq(1L), any())).thenThrow(new AdoptionRuleException("No."));

        mockMvc.perform(get("/vet/adoptions/new").param("petId", "1"))
                .andExpect(redirectedUrl("/vet/pets/1")).andExpect(flash().attribute("errorMessage", "No."));
        mockMvc.perform(post("/vet/adoptions/new").param("petId", "1").with(csrf())
                        .param("title", "T").param("description", "D"))
                .andExpect(redirectedUrl("/vet/pets/1"));
    }

    @Test
    void blankFieldsAreFieldErrors() throws Exception {
        when(adoptionService.requireListablePetName(1L)).thenReturn("Buddy");

        mockMvc.perform(post("/vet/adoptions/new").param("petId", "1").with(csrf())
                        .param("title", " ").param("description", ""))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("listingForm", "title", "description"))
                .andExpect(content().string(containsString("Please enter a title.")));
        mockMvc.perform(post("/vet/adoptions/7/edit").with(csrf()).param("title", ""))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Edit listing")));
        verify(adoptionService, never()).create(any(), any());
        verify(adoptionService, never()).update(any(), any());
    }

    @Test
    void editOfAClosedListingShowsTheError() throws Exception {
        when(adoptionService.getForm(7L)).thenThrow(new AdoptionRuleException("Not editable."));

        mockMvc.perform(get("/vet/adoptions/7/edit"))
                .andExpect(redirectedUrl("/vet/adoptions/7"))
                .andExpect(flash().attribute("errorMessage", "Not editable."));
        mockMvc.perform(post("/vet/adoptions/7/edit").with(csrf()).param("title", ""))
                .andExpect(redirectedUrl("/vet/adoptions/7"));
    }

    @Test
    void editSavesAndRedirects() throws Exception {
        mockMvc.perform(post("/vet/adoptions/7/edit").with(csrf()).param("title", "T").param("description", "D"))
                .andExpect(redirectedUrl("/vet/adoptions/7"));
        verify(adoptionService).update(eq(7L), any());
        verify(adoptionService, never()).transition(any(), any());
    }

    @Test
    void unknownListingShowsThe404Page() throws Exception {
        when(adoptionService.getDetails(99L)).thenThrow(new NotFoundException("Listing not found: 99"));

        mockMvc.perform(get("/vet/adoptions/99")).andExpect(status().isNotFound());
        mockMvc.perform(get("/vet/adoptions/abc")).andExpect(status().isNotFound());
    }

    @Test
    void textIsEscaped() throws Exception {
        when(adoptionService.requireListablePetName(1L)).thenReturn("<b>x</b>");

        mockMvc.perform(get("/vet/adoptions/new").param("petId", "1"))
                .andExpect(content().string(not(containsString("<b>x</b>"))));
    }

    // --- application decisions (Y6) ---

    @ParameterizedTest
    @EnumSource(ListingStatus.class)
    void decisionButtonsAppearOnlyForPendingApplications(ListingStatus status) throws Exception {
        boolean approvable = status == ListingStatus.ACTIVE || status == ListingStatus.RESERVED;
        when(adoptionService.getDetails(7L)).thenReturn(details(status, true));

        String html = mockMvc.perform(get("/vet/adoptions/7")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html.contains("action=\"/vet/adoptions/7/applications/3/approve\"")).isEqualTo(approvable);
        assertThat(html).contains("action=\"/vet/adoptions/7/applications/3/reject\"");
        assertThat(html).doesNotContain("/applications/4/");        // already rejected → no buttons
        if (approvable) {
            assertThat(html).contains("data-confirm=\"Approve the application of Kerem? Buddy will be transferred");
        }
        assertThat(html).doesNotContain("onsubmit", "onclick");
    }

    @Test
    void approveRedirectsToTheNewOwnerWithAMessage() throws Exception {
        when(adoptionService.approve(7L, 3L)).thenReturn(new ApprovalResult("Buddy", 51L, "Ayşe Yılmaz", true));

        mockMvc.perform(post("/vet/adoptions/7/applications/3/approve").with(csrf()))
                .andExpect(redirectedUrl("/vet/owners/51"))
                .andExpect(flash().attribute("successMessage", "Buddy was transferred to Ayşe Yılmaz."));
    }

    @Test
    void approveRuleViolationShowsTheErrorOnTheListing() throws Exception {
        when(adoptionService.approve(7L, 3L))
                .thenThrow(new AdoptionRuleException("This contact belongs to a staff account."));

        mockMvc.perform(post("/vet/adoptions/7/applications/3/approve").with(csrf()))
                .andExpect(redirectedUrl("/vet/adoptions/7"))
                .andExpect(flash().attribute("errorMessage", "This contact belongs to a staff account."));
    }

    @Test
    void rejectRedirectsBackToTheApplications() throws Exception {
        mockMvc.perform(post("/vet/adoptions/7/applications/3/reject").with(csrf()))
                .andExpect(redirectedUrl("/vet/adoptions/7#applications"))
                .andExpect(flash().attribute("successMessage", "Application rejected. The applicant will be notified."));
        verify(adoptionService).reject(7L, 3L);

        doThrow(new AdoptionRuleException("Already decided.")).when(adoptionService).reject(7L, 4L);
        mockMvc.perform(post("/vet/adoptions/7/applications/4/reject").with(csrf()))
                .andExpect(flash().attribute("errorMessage", "Already decided."));
    }

    @Test
    @WithMockUser(roles = "OWNER")
    void ownerCannotDecideApplications() throws Exception {
        mockMvc.perform(post("/vet/adoptions/7/applications/3/approve").with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/vet/adoptions/7/applications/3/reject").with(csrf()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(adoptionService);
    }

    @Test
    @WithAnonymousUser
    void anonymousCannotDecideApplications() throws Exception {
        mockMvc.perform(post("/vet/adoptions/7/applications/3/approve").with(csrf()))
                .andExpect(redirectedUrl("/login"));
        verifyNoInteractions(adoptionService);
    }

    @Test
    void decisionsNeedTheCsrfToken() throws Exception {
        mockMvc.perform(post("/vet/adoptions/7/applications/3/approve")).andExpect(status().isForbidden());
        mockMvc.perform(post("/vet/adoptions/7/applications/3/reject")).andExpect(status().isForbidden());
        verifyNoInteractions(adoptionService);
    }

    @Test
    void unknownOrInvalidApplicationIsNotFound() throws Exception {
        when(adoptionService.approve(7L, 99L)).thenThrow(new NotFoundException("Application not found: 99"));
        doThrow(new NotFoundException("Application not found: 99")).when(adoptionService).reject(7L, 99L);

        mockMvc.perform(post("/vet/adoptions/7/applications/99/approve").with(csrf()))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/vet/adoptions/7/applications/99/reject").with(csrf()))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/vet/adoptions/7/applications/abc/approve").with(csrf()))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/vet/adoptions/x/applications/3/reject").with(csrf()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/vet/adoptions/7/applications/3/approve"))
                .andExpect(status().is4xxClientError());
    }

    private static List<ListingAction> allowedIn(ListingStatus status) {
        AdoptionListing listing = new AdoptionListing();
        listing.setStatus(status);
        return ListingAction.allowedIn(listing.state());
    }

    private static ListingDetails details(ListingStatus status, boolean editable) {
        LocalDateTime time = LocalDateTime.of(2026, 11, 30, 12, 0);
        return new ListingDetails(7L, "Title", "Text", status, EnumLabels.of(status), 1L, "Buddy", "Dog", null,
                "Dr. Vet", time, time, editable, true, allowedIn(status),
                status == ListingStatus.ACTIVE || status == ListingStatus.RESERVED,
                List.of(new ApplicationItem(3L, "Kerem", "kerem@example.com", null, "Hi",
                                ApplicationStatus.PENDING, "Pending", time),
                        new ApplicationItem(4L, "Mehmet", null, "+905321234567", null,
                                ApplicationStatus.REJECTED, "Rejected", time)));
    }
}
