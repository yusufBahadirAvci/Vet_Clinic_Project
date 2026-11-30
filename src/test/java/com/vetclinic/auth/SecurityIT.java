package com.vetclinic.auth;

import com.vetclinic.AbstractIntegrationTest;
import com.vetclinic.auth.domain.OtpCode;
import com.vetclinic.auth.repository.OtpCodeRepository;
import com.vetclinic.notification.domain.SmsOutboxMessage;
import com.vetclinic.notification.repository.SmsOutboxRepository;
import com.vetclinic.pet.domain.Pet;
import com.vetclinic.pet.domain.Species;
import com.vetclinic.pet.repository.PetRepository;
import com.vetclinic.user.domain.User;
import com.vetclinic.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.vetclinic.support.TestData.owner;
import static com.vetclinic.support.TestData.pet;
import static com.vetclinic.support.TestData.vet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Security behaviour through the real filter chain and a real database (C5). */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class SecurityIT extends AbstractIntegrationTest {

    private static final String PHONE_A = "+905320000011";
    private static final String PHONE_B = "+905320000012";
    private static final String KNOWN_CODE = "424242";
    private static final Pattern CODE_IN_MESSAGE = Pattern.compile("code is (\\d{6})");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PetRepository petRepository;
    @Autowired
    private OtpCodeRepository otpCodeRepository;
    @Autowired
    private SmsOutboxRepository smsOutboxRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private User ownerA;
    private User ownerB;
    private Pet petOfB;

    @BeforeEach
    void setUp() {
        cleanUp();
        ownerA = owner("Security Owner A", "a@security.test");
        ownerA.setPhone(PHONE_A);
        ownerA = userRepository.save(ownerA);
        ownerB = owner("Security Owner B", "b@security.test");
        ownerB.setPhone(PHONE_B);
        ownerB = userRepository.save(ownerB);
        petOfB = petRepository.save(pet("Misty", Species.CAT, ownerB));
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM otp_codes");
        jdbcTemplate.update("DELETE FROM sms_outbox");
        jdbcTemplate.update("DELETE FROM pets WHERE owner_id IN (SELECT id FROM users WHERE email LIKE '%@security.test')");
        jdbcTemplate.update("DELETE FROM users WHERE email LIKE '%@security.test'");
    }

    // ---- access control ----

    @Test
    void ownerCannotOpenAnotherOwnersPet() throws Exception {
        mockMvc.perform(get("/my/pets/" + petOfB.getId()).with(user(AppUserPrincipal.from(ownerA))))
                .andExpect(status().isNotFound());
    }

    @Test
    void ownerCannotOpenTheVetPanel() throws Exception {
        mockMvc.perform(get("/vet").with(user(AppUserPrincipal.from(ownerA))))
                .andExpect(status().isForbidden());
    }

    @Test
    void vetCannotOpenTheOwnerPortal() throws Exception {
        User theVet = userRepository.save(vet("Security Vet", "vet@security.test"));

        mockMvc.perform(get("/my/pets").with(user(AppUserPrincipal.from(theVet))))
                .andExpect(status().isForbidden());
    }

    @Test
    void anonymousVisitorIsSentToTheLoginPage() throws Exception {
        mockMvc.perform(get("/my/pets"))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("/login"));
    }

    // ---- CSRF and session ----

    @Test
    void verifyWithoutCsrfTokenIsForbidden() throws Exception {
        mockMvc.perform(post("/login/verify").param("code", "123456"))
                .andExpect(status().isForbidden());
    }

    @Test
    void resendWithoutCsrfTokenIsForbidden() throws Exception {
        mockMvc.perform(post("/login/resend")).andExpect(status().isForbidden());
    }

    @Test
    void sessionIdChangesAfterLogin() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(post("/login").session(session).with(csrf()).param("contact", PHONE_A))
                .andExpect(redirectedUrl("/login/verify"));
        replaceStoredCodeWithKnownOne(PHONE_A);
        String idBeforeLogin = session.getId();

        mockMvc.perform(post("/login/verify").session(session).with(csrf()).param("code", KNOWN_CODE))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("/my/pets"));

        assertThat(session.getId()).isNotEqualTo(idBeforeLogin);
    }

    // ---- rate limiting ----

    @Test
    void secondCodeRequestWithinSixtySecondsIsRefused() throws Exception {
        MockHttpSession session = new MockHttpSession();
        requestCode(session, PHONE_A).andExpect(flash().attributeExists("successMessage"));

        requestCode(session, PHONE_A)
                .andExpect(redirectedUrl("/login/verify"))
                .andExpect(flash().attribute("errorMessage", startsWith("Please wait ")))
                .andExpect(flash().attribute("errorMessage", containsString("seconds before requesting a new code")))
                .andExpect(flash().attributeCount(1));

        assertThat(smsOutboxRepository.count()).isEqualTo(1);
        assertThat(otpCodeRepository.count()).isEqualTo(1);
    }

    @Test
    void resendWithinSixtySecondsIsRefused() throws Exception {
        MockHttpSession session = new MockHttpSession();
        requestCode(session, PHONE_A);

        mockMvc.perform(post("/login/resend").session(session).with(csrf()))
                .andExpect(redirectedUrl("/login/verify"))
                .andExpect(flash().attribute("errorMessage", startsWith("Please wait ")));

        assertThat(smsOutboxRepository.count()).isEqualTo(1);
    }

    @Test
    void anotherBrowserIsAlsoHeldBackByTheCodesInTheDatabase() throws Exception {
        requestCode(new MockHttpSession(), PHONE_A);

        requestCode(new MockHttpSession(), PHONE_A)
                .andExpect(flash().attribute("errorMessage", startsWith("Please wait ")));

        assertThat(otpCodeRepository.count()).isEqualTo(1);
    }

    @Test
    void unregisteredContactGetsTheSameWaitMessage() throws Exception {
        MockHttpSession session = new MockHttpSession();
        String unknown = "0532 000 99 99";
        requestCode(session, unknown).andExpect(flash().attributeExists("successMessage"));

        requestCode(session, unknown)
                .andExpect(redirectedUrl("/login/verify"))
                .andExpect(flash().attribute("errorMessage", startsWith("Please wait ")))
                .andExpect(flash().attribute("errorMessage", containsString("seconds before requesting a new code")));

        assertThat(smsOutboxRepository.count()).isZero();
        assertThat(otpCodeRepository.count()).isZero();
    }

    @Test
    void sixthCodeRequestInAnHourIsRefused() throws Exception {
        for (int i = 1; i <= 5; i++) {
            requestCode(new MockHttpSession(), PHONE_A).andExpect(flash().attributeExists("successMessage"));
            // Pretend the code was requested two minutes earlier, so the 60-second rule does not apply.
            jdbcTemplate.update("UPDATE otp_codes SET created_at = created_at - interval '2 minutes'");
        }
        assertThat(otpCodeRepository.count()).isEqualTo(5);

        requestCode(new MockHttpSession(), PHONE_A)
                .andExpect(redirectedUrl("/login/verify"))
                .andExpect(flash().attribute("errorMessage", "Too many codes requested. Please try again in an hour."));

        assertThat(otpCodeRepository.count()).isEqualTo(5);
        assertThat(smsOutboxRepository.count()).isEqualTo(5);
    }

    @Test
    void verifyPageShowsTheCountdownAndLoadsItsScriptFromAFile() throws Exception {
        MockHttpSession session = new MockHttpSession();
        requestCode(session, PHONE_A);

        mockMvc.perform(get("/login/verify").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"resend-button\"")))
                .andExpect(content().string(containsString("data-wait-seconds=\"")))
                .andExpect(content().string(containsString("/js/resend-countdown.js")));
    }

    // ---- logging ----

    @Test
    void logsContainNeitherTheCodeNorTheFullPhoneNumber(CapturedOutput output) throws Exception {
        MockHttpSession session = new MockHttpSession();
        requestCode(session, PHONE_A);
        String code = lastSentCode();
        mockMvc.perform(post("/login/verify").session(session).with(csrf()).param("code", "000000"));
        mockMvc.perform(post("/login/verify").session(session).with(csrf()).param("code", code));
        // An unregistered number goes through the same code path.
        requestCode(new MockHttpSession(), "0532 000 99 98");

        assertThat(output.getAll()).contains("+90532*****11");   // the masked number is logged (the capture works)
        assertThat(output.getAll()).doesNotContain(PHONE_A);
        assertThat(output.getAll()).doesNotContain("0532 000 99 98").doesNotContain("+905320009998");
        assertThat(output.getAll()).doesNotContain(code);
    }

    private org.springframework.test.web.servlet.ResultActions requestCode(MockHttpSession session, String contact)
            throws Exception {
        return mockMvc.perform(post("/login").session(session).with(csrf()).param("contact", contact));
    }

    private String lastSentCode() {
        SmsOutboxMessage message = smsOutboxRepository.findTop50ByOrderByCreatedAtDesc().get(0);
        Matcher matcher = CODE_IN_MESSAGE.matcher(message.getMessage());
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private void replaceStoredCodeWithKnownOne(String destination) {
        OtpCode otp = otpCodeRepository.findTopByDestinationOrderByCreatedAtDesc(destination).orElseThrow();
        otp.setCodeHash(passwordEncoder.encode(KNOWN_CODE));
        otpCodeRepository.save(otp);
    }
}
