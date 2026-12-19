package com.vetclinic.adoption.service;

import com.vetclinic.AbstractIntegrationTest;
import com.vetclinic.adoption.domain.AdoptionApplication;
import com.vetclinic.adoption.domain.AdoptionListing;
import com.vetclinic.adoption.domain.AdoptionRuleException;
import com.vetclinic.adoption.domain.ApplicationStatus;
import com.vetclinic.adoption.domain.ListingStatus;
import com.vetclinic.adoption.repository.AdoptionApplicationRepository;
import com.vetclinic.adoption.repository.AdoptionListingRepository;
import com.vetclinic.auth.AppUserPrincipal;
import com.vetclinic.auth.OtpRateLimiter;
import com.vetclinic.auth.OtpRateLimiterTestSupport;
import com.vetclinic.auth.domain.OtpCode;
import com.vetclinic.auth.repository.OtpCodeRepository;
import com.vetclinic.common.service.DashboardService;
import com.vetclinic.notification.NotificationService;
import com.vetclinic.notification.domain.SmsOutboxMessage;
import com.vetclinic.notification.repository.SmsOutboxRepository;
import com.vetclinic.pet.domain.Pet;
import com.vetclinic.pet.domain.Species;
import com.vetclinic.pet.repository.PetRepository;
import com.vetclinic.user.domain.Role;
import com.vetclinic.user.domain.User;
import com.vetclinic.user.repository.UserRepository;
import com.vetclinic.vaccination.domain.Vaccination;
import com.vetclinic.vaccination.domain.Vaccine;
import com.vetclinic.vaccination.repository.VaccinationRepository;
import com.vetclinic.vaccination.repository.VaccineRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Random;

import static com.vetclinic.support.TestData.listing;
import static com.vetclinic.support.TestData.pet;
import static com.vetclinic.support.TestData.vaccine;
import static com.vetclinic.support.TestData.vet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Y6 end to end with a real database and the real filter chain. Not {@code @Transactional}: the adoption listeners
 * only run after a real commit. Applicants have phone numbers only, so every message lands in {@code sms_outbox}
 * (no mail server needed), and the new owner logs in with a code sent there.
 */
@AutoConfigureMockMvc
class AdoptionApprovalIT extends AbstractIntegrationTest {

    private static final String KNOWN_CODE = "424242";
    private static final String MARKER = "@y6-approval.test";

    @MockitoSpyBean
    private NotificationService notificationService;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private AdoptionService adoptionService;
    @Autowired
    private DashboardService dashboardService;
    @Autowired
    private TransactionTemplate transactionTemplate;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PetRepository petRepository;
    @Autowired
    private VaccineRepository vaccineRepository;
    @Autowired
    private VaccinationRepository vaccinationRepository;
    @Autowired
    private AdoptionListingRepository listingRepository;
    @Autowired
    private AdoptionApplicationRepository applicationRepository;
    @Autowired
    private SmsOutboxRepository smsOutboxRepository;
    @Autowired
    private OtpCodeRepository otpCodeRepository;
    @Autowired
    private OtpRateLimiter otpRateLimiter;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private Clock clock;

    private String winnerPhone;
    private String loserPhone;
    private User theVet;
    private Pet pet;
    private AdoptionListing listing;
    private AdoptionApplication winner;
    private AdoptionApplication loser;

    @BeforeEach
    void setUp() {
        OtpRateLimiterTestSupport.reset(otpRateLimiter);
        int base = new Random().nextInt(5_000_000) * 2;
        winnerPhone = "+90533" + String.format("%07d", base);
        loserPhone = "+90533" + String.format("%07d", base + 1);

        theVet = userRepository.save(vet("Dr. Approval", "vet" + MARKER));
        pet = petRepository.save(pet("Buddy", Species.DOG, null));
        Vaccine rabies = vaccineRepository.save(vaccine("Y6 Rabies", Species.DOG));
        Vaccination dose = new Vaccination();
        dose.setPet(pet);
        dose.setVaccine(rabies);
        dose.setVet(theVet);
        dose.setAdministeredAt(LocalDate.now(clock).minusMonths(2));
        dose.setNextDueDate(LocalDate.now(clock).plusMonths(10));
        dose.setLotNumber("LOT-Y6");
        vaccinationRepository.save(dose);

        listing = listingRepository.save(listing(pet, theVet, ListingStatus.ACTIVE));
        winner = applicationRepository.save(application("Zeynep Approval", winnerPhone));
        loser = applicationRepository.save(application("Mehmet Second", loserPhone));
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM sms_outbox WHERE phone IN (?, ?)", winnerPhone, loserPhone);
        jdbcTemplate.update("DELETE FROM otp_codes WHERE destination IN (?, ?)", winnerPhone, loserPhone);
        jdbcTemplate.update("DELETE FROM adoption_applications WHERE listing_id = ?", listing.getId());
        jdbcTemplate.update("DELETE FROM adoption_listings WHERE id = ?", listing.getId());
        jdbcTemplate.update("DELETE FROM vaccinations WHERE pet_id = ?", pet.getId());
        jdbcTemplate.update("DELETE FROM vaccines WHERE name = 'Y6 Rabies'");
        jdbcTemplate.update("DELETE FROM pets WHERE id = ?", pet.getId());
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE ? OR phone IN (?, ?)",
                "%" + MARKER, winnerPhone, loserPhone);
        OtpRateLimiterTestSupport.reset(otpRateLimiter);
    }

    @Test
    void approvedApplicantLogsInWithACodeAndSeesThePetWithItsVaccinations() throws Exception {
        long pendingBefore = dashboardService.getStats().pendingApplicationCount();

        // 1. the vet approves
        MvcResult approved = mockMvc.perform(post("/vet/adoptions/{id}/applications/{appId}/approve",
                        listing.getId(), winner.getId()).with(user(AppUserPrincipal.from(theVet))).with(csrf()))
                .andExpect(status().isFound())
                .andExpect(flash().attribute("successMessage", "Buddy was transferred to Zeynep Approval."))
                .andReturn();

        User newOwner = userRepository.findByPhone(winnerPhone).orElseThrow();
        assertThat(approved.getResponse().getRedirectedUrl()).isEqualTo("/vet/owners/" + newOwner.getId());
        assertThat(newOwner.getRole()).isEqualTo(Role.OWNER);
        assertThat(newOwner.getFullName()).isEqualTo("Zeynep Approval");
        assertThat(newOwner.getEmail()).isNull();
        assertThat(newOwner.getKvkkConsentAt()).isNotNull();
        assertThat(petRepository.findById(pet.getId()).orElseThrow().getOwner().getId()).isEqualTo(newOwner.getId());
        assertThat(listingRepository.findById(listing.getId()).orElseThrow().getStatus())
                .isEqualTo(ListingStatus.ADOPTED);
        assertThat(applicationRepository.findById(winner.getId()).orElseThrow())
                .satisfies(a -> assertThat(a.getStatus()).isEqualTo(ApplicationStatus.APPROVED))
                .satisfies(a -> assertThat(a.getDecidedAt()).isNotNull());
        assertThat(applicationRepository.findById(loser.getId()).orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.REJECTED);
        assertThat(dashboardService.getStats().pendingApplicationCount()).isEqualTo(pendingBefore - 2);

        // 2. the messages were sent after commit: welcome (with login help) to the winner, rejection to the other
        assertThat(messagesFor(winnerPhone)).singleElement().satisfies(sms -> assertThat(sms.getMessage())
                .startsWith("Congratulations! Buddy is now yours.").contains("/login", "6-digit code"));
        assertThat(messagesFor(loserPhone)).singleElement().satisfies(sms -> assertThat(sms.getMessage())
                .contains("could not approve your application"));

        // the owner page the vet lands on lists the pet
        mockMvc.perform(get("/vet/owners/{id}", newOwner.getId()).with(user(AppUserPrincipal.from(theVet))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Buddy")));

        // 3. the new owner logs in with a one-time code
        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(post("/login").session(session).with(csrf()).param("contact", winnerPhone))
                .andExpect(redirectedUrl("/login/verify"));
        OtpCode otp = otpCodeRepository.findTopByDestinationOrderByCreatedAtDesc(winnerPhone).orElseThrow();
        otp.setCodeHash(passwordEncoder.encode(KNOWN_CODE));
        otpCodeRepository.save(otp);
        MvcResult verified = mockMvc.perform(post("/login/verify").session(session).with(csrf())
                        .param("code", KNOWN_CODE))
                .andExpect(redirectedUrl("/my/pets"))
                .andReturn();
        MockHttpSession loggedIn = (MockHttpSession) verified.getRequest().getSession(false);

        // 4. ... and sees the pet and the vaccination history from before the adoption
        mockMvc.perform(get("/my/pets").session(loggedIn))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Buddy")));
        mockMvc.perform(get("/my/pets/{id}", pet.getId()).session(loggedIn))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Y6 Rabies")))
                .andExpect(content().string(containsString("LOT-Y6")));

        // 5. the public page says the pet found a home
        mockMvc.perform(get("/adoptions/{id}", listing.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("This friend has found a home")));
    }

    @Test
    void rolledBackApprovalChangesNothingAndSendsNothing() {
        transactionTemplate.executeWithoutResult(status -> {
            adoptionService.approve(listing.getId(), winner.getId());
            status.setRollbackOnly();
        });

        assertUntouched();
    }

    @Test
    void failedApprovalRollsBackAndSendsNothing() {
        // the winner's phone belongs to a staff account → the rule fails after the lookups
        jdbcTemplate.update("UPDATE users SET phone = ? WHERE id = ?", winnerPhone, theVet.getId());

        assertThatThrownBy(() -> adoptionService.approve(listing.getId(), winner.getId()))
                .isInstanceOf(AdoptionRuleException.class)
                .hasMessage("This contact belongs to a staff account.");

        assertUntouched();
    }

    @Test
    void closingTheListingRejectsThePendingApplicationsAndTellsTheApplicants() throws Exception {
        mockMvc.perform(post("/vet/adoptions/{id}/close", listing.getId())
                        .with(user(AppUserPrincipal.from(theVet))).with(csrf()))
                .andExpect(redirectedUrl("/vet/adoptions/" + listing.getId()));

        assertThat(applicationRepository.findAllByListingIdAndStatus(listing.getId(), ApplicationStatus.REJECTED))
                .hasSize(2);
        assertThat(messagesFor(winnerPhone)).hasSize(1);
        assertThat(messagesFor(loserPhone)).hasSize(1);
    }

    private void assertUntouched() {
        assertThat(userRepository.findAll()).noneMatch(u -> winnerPhone.equals(u.getPhone()) && u.getRole() == Role.OWNER);
        assertThat(petRepository.findById(pet.getId()).orElseThrow().getOwner()).isNull();
        assertThat(listingRepository.findById(listing.getId()).orElseThrow().getStatus())
                .isEqualTo(ListingStatus.ACTIVE);
        assertThat(applicationRepository.findAllByListingIdAndStatus(listing.getId(), ApplicationStatus.PENDING))
                .hasSize(2);
        verifyNoInteractions(notificationService);
        assertThat(messagesFor(winnerPhone)).isEmpty();
        assertThat(messagesFor(loserPhone)).isEmpty();
    }

    private AdoptionApplication application(String name, String phone) {
        AdoptionApplication application = new AdoptionApplication();
        application.setListing(listing);
        application.setApplicantName(name);
        application.setApplicantPhone(phone);
        application.setKvkkConsent(true);
        application.setStatus(ApplicationStatus.PENDING);
        return application;
    }

    private List<SmsOutboxMessage> messagesFor(String phone) {
        return smsOutboxRepository.findAll().stream().filter(m -> phone.equals(m.getPhone())).toList();
    }
}
