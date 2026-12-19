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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
    /** The code stands alone on its own line (no punctuation next to it). */
    private static final Pattern CODE_IN_MESSAGE = Pattern.compile("(?m)^(\\d{6})$");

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
    @Autowired
    private OtpRateLimiter otpRateLimiter;
    @Autowired
    private MovableClock testClock;

    /** The application clock, which a test can move forward (the real one is only used for "now"). */
    static class MovableClock extends Clock {
        private volatile Duration offset = Duration.ZERO;
        private final ZoneId zone = ZoneId.of("Europe/Istanbul");

        void advance(Duration duration) {
            offset = offset.plus(duration);
        }

        void resetOffset() {
            offset = Duration.ZERO;
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId newZone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.now().plus(offset);
        }
    }

    @TestConfiguration
    static class MovableClockConfig {
        @Bean
        @Primary
        MovableClock movableClock() {
            return new MovableClock();
        }
    }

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
        testClock.resetOffset();
        otpRateLimiter.reset();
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

    @Test
    void csrfTokenFromBeforeTheLoginStopsWorkingAfterTheLogin() throws Exception {
        MockHttpSession session = new MockHttpSession();
        String tokenBeforeLogin = csrfTokenOf(mockMvc.perform(get("/login").session(session)).andExpect(status().isOk()));
        mockMvc.perform(post("/login").session(session).param("_csrf", tokenBeforeLogin).param("contact", PHONE_A))
                .andExpect(redirectedUrl("/login/verify"));
        replaceStoredCodeWithKnownOne(PHONE_A);
        mockMvc.perform(post("/login/verify").session(session).param("_csrf", tokenBeforeLogin)
                        .param("code", KNOWN_CODE))
                .andExpect(redirectedUrl("/my/pets"));

        // The anonymous visit's token is dead in the logged-in session ...
        mockMvc.perform(post("/logout").session(session).param("_csrf", tokenBeforeLogin))
                .andExpect(status().isForbidden());
        // ... and the token on the pages of the logged-in session works.
        String tokenAfterLogin = csrfTokenOf(mockMvc.perform(get("/my/pets").session(session)).andExpect(status().isOk()));
        mockMvc.perform(post("/logout").session(session).param("_csrf", tokenAfterLogin))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("/?logout"));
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
        // The test clock moves past the 60-second gap between two codes, so only the hourly limit is tested.
        for (int i = 0; i < 5; i++) {
            requestCode(new MockHttpSession(), PHONE_A, "10.7.0." + i)
                    .andExpect(flash().attributeExists("successMessage"));
            testClock.advance(Duration.ofSeconds(61));
        }

        requestCode(new MockHttpSession(), PHONE_A, "10.7.1.1")
                .andExpect(redirectedUrl("/login/verify"))
                .andExpect(flash().attribute("errorMessage", startsWith("Too many codes requested.")));

        assertThat(otpCodeRepository.count()).isEqualTo(5);
    }

    @Test
    void aNewSessionGetsTheSameAnswerForARegisteredAndAnUnregisteredContact() throws Exception {
        String unknown = "0532 000 99 99";
        // First request, then a second one from a different browser (no cookie) right away.
        requestCode(new MockHttpSession(), PHONE_A, "10.0.0.1").andExpect(flash().attributeExists("successMessage"));
        requestCode(new MockHttpSession(), unknown, "10.0.0.1").andExpect(flash().attributeExists("successMessage"));

        String registered = errorOf(requestCode(new MockHttpSession(), PHONE_A, "10.0.0.2"));
        String unregistered = errorOf(requestCode(new MockHttpSession(), unknown, "10.0.0.2"));

        assertThat(registered).startsWith("Please wait ").endsWith("seconds before requesting a new code");
        assertThat(unregistered).isEqualTo(registered);
        assertThat(smsOutboxRepository.count()).isEqualTo(1);
    }

    @Test
    void lockoutMessagesAreTheSameForARegisteredAndAnUnregisteredContact() throws Exception {
        List<String> registered = wrongCodeMessages(PHONE_A, "10.1.0.");
        List<String> unregistered = wrongCodeMessages("+905320009999", "10.2.0.");

        assertThat(registered).hasSize(6).containsExactlyElementsOf(unregistered);
        assertThat(registered.get(0)).isEqualTo("The code is invalid or has expired");
        assertThat(registered.get(4)).isEqualTo("Too many failed attempts, please request a new code");
        assertThat(registered.get(5)).isEqualTo("Too many failed attempts, please request a new code");
    }

    @Test
    void addressLimitStopsAScanOfManyContacts() throws Exception {
        for (int i = 0; i < 10; i++) {
            requestCode(new MockHttpSession(), "0532 000 88 0" + i, "10.0.0.5")
                    .andExpect(redirectedUrl("/login/verify"));
        }

        requestCode(new MockHttpSession(), "0532 000 88 99", "10.0.0.5")
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Too many requests. Please try again in 10 minutes.")));
    }

    @Test
    void parallelRequestsForOneContactSendExactlyOneCode() throws Exception {
        List<Integer> statuses = inParallel(30, i -> requestCode(new MockHttpSession(), PHONE_A, "10.3.0." + i)
                .andReturn().getResponse().getStatus());

        assertThat(statuses).allMatch(status -> status == 302);
        assertThat(otpCodeRepository.count()).isEqualTo(1);
        assertThat(smsOutboxRepository.count()).isEqualTo(1);
    }

    @Test
    void parallelWrongGuessesCannotGoPastFiveAttempts() throws Exception {
        requestCode(new MockHttpSession(), PHONE_A, "10.0.0.1");
        replaceStoredCodeWithKnownOne(PHONE_A);

        List<String> messages = inParallel(40, i -> {
            MockHttpSession session = new MockHttpSession();
            session.setAttribute("otpContact", PHONE_A);
            return errorOf(verifyCode(session, "000000", "10.4.0." + i));
        });

        assertThat(messages).hasSize(40).doesNotContainNull();
        assertThat(jdbcTemplate.queryForObject("SELECT attempt_count FROM otp_codes", Integer.class)).isEqualTo(5);
        assertThat(jdbcTemplate.queryForObject("SELECT used_at FROM otp_codes", java.sql.Timestamp.class)).isNull();
    }

    @Test
    void theCorrectCodeCannotBeUsedByTwoBrowsersAtOnce() throws Exception {
        requestCode(new MockHttpSession(), PHONE_A, "10.0.0.1");
        replaceStoredCodeWithKnownOne(PHONE_A);

        List<String> locations = inParallel(8, i -> {
            MockHttpSession session = new MockHttpSession();
            session.setAttribute("otpContact", PHONE_A);
            return verifyCode(session, KNOWN_CODE, "10.5.0." + i).andReturn().getResponse().getRedirectedUrl();
        });

        assertThat(locations).filteredOn("/my/pets"::equals).hasSize(1);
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

    @Test
    void logsContainNotTheFullEmailAddress(CapturedOutput output) throws Exception {
        requestCode(new MockHttpSession(), "a@security.test");
        requestCode(new MockHttpSession(), "unknown.person@security.test");

        assertThat(output.getAll()).contains("*@security.test");
        assertThat(output.getAll()).doesNotContain("a@security.test").doesNotContain("unknown.person@security.test");
    }

    private ResultActions requestCode(MockHttpSession session, String contact) throws Exception {
        return mockMvc.perform(post("/login").session(session).with(csrf()).param("contact", contact));
    }

    private ResultActions requestCode(MockHttpSession session, String contact, String address) throws Exception {
        return mockMvc.perform(post("/login").session(session).with(csrf()).param("contact", contact)
                .with(request -> {
                    request.setRemoteAddr(address);
                    return request;
                }));
    }

    private ResultActions verifyCode(MockHttpSession session, String code, String address) throws Exception {
        return mockMvc.perform(post("/login/verify").session(session).with(csrf()).param("code", code)
                .with(request -> {
                    request.setRemoteAddr(address);
                    return request;
                }));
    }

    /** The error shown to the user: a flash message after a redirect, or a message on the page itself. */
    private static String errorOf(ResultActions actions) {
        MvcResult result = actions.andReturn();
        Object flash = result.getFlashMap().get("errorMessage");
        if (flash != null) {
            return flash.toString();
        }
        return result.getModelAndView() == null ? null
                : (String) result.getModelAndView().getModel().get("errorMessage");
    }

    /** Requests a code for the contact, then enters six wrong codes from six different addresses. */
    private List<String> wrongCodeMessages(String contact, String addressPrefix) throws Exception {
        MockHttpSession session = new MockHttpSession();
        requestCode(session, contact, addressPrefix + "99");
        List<String> messages = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            messages.add(errorOf(verifyCode(session, "000000", addressPrefix + i)));
        }
        return messages;
    }

    private interface Call<T> {
        T run(int index) throws Exception;
    }

    /** Runs the call from {@code threads} threads that all start at the same moment. */
    private static <T> List<T> inParallel(int threads, Call<T> call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.run(index);
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private static final Pattern CSRF_FIELD = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"");

    private static String csrfTokenOf(ResultActions page) throws Exception {
        Matcher matcher = CSRF_FIELD.matcher(page.andReturn().getResponse().getContentAsString());
        assertThat(matcher.find()).as("the page has a hidden _csrf field").isTrue();
        return matcher.group(1);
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
