package com.vetclinic.adoption.web;

import com.vetclinic.AbstractIntegrationTest;
import com.vetclinic.adoption.domain.AdoptionApplication;
import com.vetclinic.adoption.domain.AdoptionListing;
import com.vetclinic.adoption.domain.ApplicationStatus;
import com.vetclinic.adoption.domain.ListingStatus;
import com.vetclinic.adoption.repository.AdoptionApplicationRepository;
import com.vetclinic.adoption.repository.AdoptionListingRepository;
import com.vetclinic.pet.domain.Gender;
import com.vetclinic.pet.domain.Pet;
import com.vetclinic.pet.domain.Species;
import com.vetclinic.pet.repository.PetRepository;
import com.vetclinic.user.domain.User;
import com.vetclinic.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

import static com.vetclinic.support.TestData.listing;
import static com.vetclinic.support.TestData.pet;
import static com.vetclinic.support.TestData.vet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Full stack (MockMvc + real PostgreSQL), anonymous visitor. Rolled back after each test. */
@AutoConfigureMockMvc
@Transactional
@ExtendWith(OutputCaptureExtension.class)
class PublicAdoptionControllerIT extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private AdoptionListingRepository listingRepository;
    @Autowired
    private AdoptionApplicationRepository applicationRepository;
    @Autowired
    private PetRepository petRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private Clock clock;

    private AdoptionListing active;
    private AdoptionListing draft;
    private AdoptionListing reserved;

    @BeforeEach
    void setUp() {
        User vet = userRepository.save(vet("Dr. Vet", "vet@y5.test"));
        LocalDate today = LocalDate.now(clock);
        active = newListing(vet, "Activedog", Species.DOG, Gender.MALE, today.minusYears(2), ListingStatus.ACTIVE);
        reserved = newListing(vet, "Reservedcat", Species.CAT, Gender.FEMALE, today.minusMonths(3), ListingStatus.RESERVED);
        draft = newListing(vet, "Draftdog", Species.DOG, Gender.MALE, today.minusYears(2), ListingStatus.DRAFT);
        newListing(vet, "Closeddog", Species.DOG, Gender.MALE, today.minusYears(2), ListingStatus.CLOSED);
        newListing(vet, "Adopteddog", Species.DOG, Gender.MALE, today.minusYears(2), ListingStatus.ADOPTED);
    }

    @Test
    void anonymousListShowsOnlyActiveAndReservedListings() throws Exception {
        mockMvc.perform(get("/adoptions"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Activedog")))
                .andExpect(content().string(containsString("Reservedcat")))
                .andExpect(content().string(containsString("Interview in progress")))
                .andExpect(content().string(not(containsString("Draftdog"))))
                .andExpect(content().string(not(containsString("Closeddog"))))
                .andExpect(content().string(not(containsString("Adopteddog"))));
    }

    @Test
    void filtersBySpeciesGenderAndAge() throws Exception {
        for (String[] dogFilter : List.of(new String[]{"species", "DOG"}, new String[]{"gender", "MALE"},
                new String[]{"age", "YOUNG"})) {
            mockMvc.perform(get("/adoptions").param(dogFilter[0], dogFilter[1]))
                    .andExpect(content().string(containsString("Activedog")))
                    .andExpect(content().string(not(containsString("Reservedcat"))));
        }
        mockMvc.perform(get("/adoptions").param("age", "BABY"))
                .andExpect(content().string(containsString("Reservedcat")))
                .andExpect(content().string(not(containsString("Activedog"))));
        mockMvc.perform(get("/adoptions").param("age", "SENIOR"))
                .andExpect(content().string(containsString("No pets found")));
    }

    @Test
    void draftListingIsNotFound() throws Exception {
        mockMvc.perform(get("/adoptions/" + draft.getId())).andExpect(status().isNotFound());
        apply(draft, "kerem@y5.test", "").andExpect(status().isNotFound());
        assertThat(applicationRepository.findAllByListingIdOrderByCreatedAt(draft.getId())).isEmpty();
    }

    @Test
    void homePageShowsActiveListingsOnly() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Latest listings")))
                .andExpect(content().string(containsString("Activedog")))
                .andExpect(content().string(not(containsString("Reservedcat"))));
    }

    @Test
    void applyCreatesAPendingApplicationAndLogsNoContactDetails(CapturedOutput output) throws Exception {
        apply(active, "Kerem.Secret@Y5.test", "0532 987 65 43")
                .andExpect(redirectedUrl("/adoptions/application-received"));

        assertThat(applicationRepository.findAllByListingIdOrderByCreatedAt(active.getId())).singleElement()
                .satisfies(a -> {
                    assertThat(a.getStatus()).isEqualTo(ApplicationStatus.PENDING);
                    assertThat(a.getApplicantEmail()).isEqualTo("kerem.secret@y5.test");
                    assertThat(a.getApplicantPhone()).isEqualTo("+905329876543");
                });
        assertThat(output.getAll()).doesNotContainIgnoringCase("kerem.secret").doesNotContain("9876543", "987 65 43");
    }

    @Test
    void secondPendingApplicationIsBlockedButAllowedAfterARejection() throws Exception {
        apply(active, "kerem@y5.test", "").andExpect(status().is3xxRedirection());
        apply(active, "KEREM@y5.test", "05321112233")
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("applicationForm", "email"));

        AdoptionApplication first =
                applicationRepository.findAllByListingIdOrderByCreatedAt(active.getId()).getFirst();
        first.setStatus(ApplicationStatus.REJECTED);
        applicationRepository.saveAndFlush(first);

        apply(active, "kerem@y5.test", "").andExpect(redirectedUrl("/adoptions/application-received"));
    }

    @Test
    void reservedListingRejectsTheApplication() throws Exception {
        apply(reserved, "kerem@y5.test", "").andExpect(redirectedUrl("/adoptions/" + reserved.getId()));
        assertThat(applicationRepository.findAllByListingIdOrderByCreatedAt(reserved.getId())).isEmpty();
    }

    @Test
    @WithMockUser(roles = "VET")
    void vetSeesTheApplicationAndChangesTheStatus() throws Exception {
        apply(active, "kerem@y5.test", "");
        String url = "/vet/adoptions/" + active.getId();

        mockMvc.perform(get("/vet/adoptions")).andExpect(content().string(containsString("Draftdog")));
        mockMvc.perform(get(url)).andExpect(content().string(containsString("kerem@y5.test")));
        mockMvc.perform(post(url + "/reserve").with(csrf())).andExpect(redirectedUrl(url));
        assertThat(active.getStatus()).isEqualTo(ListingStatus.RESERVED);
        mockMvc.perform(post(url + "/reserve").with(csrf())).andExpect(redirectedUrl(url));
        assertThat(active.getStatus()).isEqualTo(ListingStatus.RESERVED);
    }

    private ResultActions apply(AdoptionListing listing, String email, String phone) throws Exception {
        return mockMvc.perform(post("/adoptions/" + listing.getId() + "/apply").with(csrf())
                .param("fullName", "Kerem Yıldız").param("email", email).param("phone", phone)
                .param("message", "Hello").param("kvkkConsent", "true"));
    }

    private AdoptionListing newListing(User vet, String name, Species species, Gender gender, LocalDate birthDate,
                                       ListingStatus status) {
        Pet pet = pet(name, species, null);
        pet.setGender(gender);
        pet.setBirthDate(birthDate);
        return listingRepository.saveAndFlush(listing(petRepository.save(pet), vet, status));
    }
}
