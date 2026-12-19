package com.vetclinic.auth.web;

import com.vetclinic.auth.OtpRateLimiter;
import com.vetclinic.auth.OtpService;
import com.vetclinic.auth.SessionLoginService;
import com.vetclinic.auth.VerifyResult;
import com.vetclinic.common.ContactNormalizer;
import com.vetclinic.user.domain.Role;
import com.vetclinic.user.domain.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.ViewResolver;
import org.springframework.web.servlet.view.RedirectView;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * The controller with the real limiter and a clock the test can move. The service is a mock that answers like
 * it does for an unknown contact; the real database and filter chain are covered by SecurityIT.
 */
class LoginControllerTest {

    private static final String PHONE = "+905321234567";

    private static final class MutableClock extends Clock {
        private volatile Instant now = Instant.parse("2026-10-31T09:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MutableClock clock = new MutableClock();
    private final OtpService otpService = mock(OtpService.class);
    private final SessionLoginService sessionLoginService = mock(SessionLoginService.class);
    private final OtpRateLimiter limiter = new OtpRateLimiter(clock);
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        when(otpService.verifyCode(anyString(), any())).thenReturn(VerifyResult.INVALID);
        // Views are not rendered here: a redirect is a redirect, anything else is an empty page.
        ViewResolver viewResolver = (name, locale) -> name.startsWith("redirect:")
                ? new RedirectView(name.substring("redirect:".length()), true)
                : (model, request, response) -> { };
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new LoginController(otpService, limiter, sessionLoginService, new ContactNormalizer()))
                .setViewResolvers(viewResolver)
                .build();
    }

    // ---- code requests ----

    @Test
    void secondRequestFromANewSessionIsHeldBackToo() throws Exception {
        requestCode(new MockHttpSession(), "0532 123 45 67", "10.0.0.1")
                .andExpect(flash().attributeExists("successMessage"));

        requestCode(new MockHttpSession(), "0532 123 45 67", "10.0.0.2")
                .andExpect(redirectedUrl("/login/verify"))
                .andExpect(flash().attribute("errorMessage", "Please wait 60 seconds before requesting a new code"));

        verify(otpService, times(1)).requestCode(PHONE);
    }

    @Test
    void anotherSpellingOfTheSameContactIsTheSameKey() throws Exception {
        requestCode(new MockHttpSession(), "05321234567", "10.0.0.1");

        requestCode(new MockHttpSession(), " +90 (532) 123-45-67 ", "10.0.0.2")
                .andExpect(flash().attributeExists("errorMessage"));
        requestCode(new MockHttpSession(), "90 532 123 45 67", "10.0.0.3")
                .andExpect(flash().attributeExists("errorMessage"));

        verify(otpService, times(1)).requestCode(PHONE);
    }

    @Test
    void emailCaseAndSpacesAreTheSameKey() throws Exception {
        requestCode(new MockHttpSession(), "Ayse@Example.com", "10.0.0.1");

        requestCode(new MockHttpSession(), "  ayse@example.COM ", "10.0.0.2")
                .andExpect(flash().attributeExists("errorMessage"));

        verify(otpService, times(1)).requestCode("ayse@example.com");
    }

    @Test
    void resendIsHeldBackByTheSameLimit() throws Exception {
        MockHttpSession session = new MockHttpSession();
        requestCode(session, PHONE, "10.0.0.1");

        mockMvc.perform(post("/login/resend").session(session).with(address("10.0.0.2")))
                .andExpect(redirectedUrl("/login/verify"))
                .andExpect(flash().attribute("errorMessage", "Please wait 60 seconds before requesting a new code"));

        verify(otpService, times(1)).requestCode(PHONE);
    }

    @Test
    void sixthRequestInAnHourIsRefusedAndTheWaitIsShownInMinutes() throws Exception {
        for (int i = 0; i < 5; i++) {
            requestCode(new MockHttpSession(), PHONE, "10.0.0." + i).andExpect(flash().attributeExists("successMessage"));
            clock.advance(Duration.ofSeconds(61));
        }

        requestCode(new MockHttpSession(), PHONE, "10.0.1.1")
                .andExpect(flash().attribute("errorMessage",
                        "Too many codes requested. Please try again in 55 minutes."));

        verify(otpService, times(5)).requestCode(PHONE);
    }

    @Test
    void manyDifferentContactsFromOneAddressAreStoppedByTheAddressLimit() throws Exception {
        for (int i = 0; i < 10; i++) {
            requestCode(new MockHttpSession(), "0532 000 00 0" + i, "10.0.0.9")
                    .andExpect(redirectedUrl("/login/verify"));
        }

        requestCode(new MockHttpSession(), "0532 000 00 99", "10.0.0.9")
                .andExpect(view().name("login"))
                .andExpect(model().attribute("errorMessage", "Too many requests. Please try again in 10 minutes."));

        verify(otpService, never()).requestCode("+905320000099");
        requestCode(new MockHttpSession(), "0532 000 00 99", "10.0.0.10").andExpect(redirectedUrl("/login/verify"));
    }

    @Test
    void resendCountsForTheAddressLimitToo() throws Exception {
        MockHttpSession session = new MockHttpSession();
        requestCode(session, PHONE, "10.0.0.9");
        for (int i = 0; i < 9; i++) {
            mockMvc.perform(post("/login/resend").session(session).with(address("10.0.0.9")));
        }

        mockMvc.perform(post("/login/resend").session(session).with(address("10.0.0.9")))
                .andExpect(redirectedUrl("/login/verify"))
                .andExpect(flash().attribute("errorMessage", "Too many requests. Please try again in 10 minutes."));
    }

    // ---- verifying codes ----

    @Test
    void fiveWrongCodesLockTheContactWhetherOrNotItHasAnAccount() throws Exception {
        MockHttpSession session = sessionWithContact();
        String invalid = "The code is invalid or has expired";
        String locked = "Too many failed attempts, please request a new code";

        for (int i = 1; i <= 4; i++) {
            verifyCode(session, "000000", "10.0.0." + i).andExpect(model().attribute("errorMessage", invalid));
        }
        verifyCode(session, "000000", "10.0.0.5").andExpect(model().attribute("errorMessage", locked));
        verifyCode(session, "000000", "10.0.0.6").andExpect(model().attribute("errorMessage", locked));

        // The sixth attempt never reached the service, so a correct code is not even checked.
        verify(otpService, times(5)).verifyCode(eq(PHONE), any());
    }

    @Test
    void wrongCodeKeepsTheResendCountdown() throws Exception {
        MockHttpSession session = new MockHttpSession();
        requestCode(session, PHONE, "10.0.0.1");
        clock.advance(Duration.ofSeconds(20));

        verifyCode(session, "000000", "10.0.0.2")
                .andExpect(model().attribute("errorMessage", "The code is invalid or has expired"))
                .andExpect(model().attribute("resendWaitSeconds", 40L));
    }

    @Test
    void lockedVerifyPageKeepsTheResendCountdown() throws Exception {
        MockHttpSession session = new MockHttpSession();
        requestCode(session, PHONE, "10.0.0.1");
        for (int i = 1; i <= 5; i++) {
            verifyCode(session, "000000", "10.0.0." + (i + 1));
        }

        verifyCode(session, "000000", "10.0.0.9")
                .andExpect(model().attribute("errorMessage", "Too many failed attempts, please request a new code"))
                .andExpect(model().attribute("resendWaitSeconds", 60L));
    }

    @Test
    void theLockIsPerContactNotPerSession() throws Exception {
        for (int i = 1; i <= 5; i++) {
            verifyCode(sessionWithContact(), "000000", "10.0.0." + i);
        }

        verifyCode(sessionWithContact(), "111111", "10.0.0.7")
                .andExpect(model().attribute("errorMessage", "Too many failed attempts, please request a new code"));
    }

    @Test
    void aNewCodeUnlocksTheContact() throws Exception {
        MockHttpSession session = sessionWithContact();
        for (int i = 1; i <= 5; i++) {
            verifyCode(session, "000000", "10.0.0." + i);
        }
        clock.advance(Duration.ofSeconds(61));
        requestCode(session, PHONE, "10.0.0.8").andExpect(flash().attributeExists("successMessage"));

        verifyCode(session, "000000", "10.0.0.9")
                .andExpect(model().attribute("errorMessage", "The code is invalid or has expired"));
    }

    @Test
    void manyVerifyAttemptsFromOneAddressAreStoppedByTheAddressLimit() throws Exception {
        for (int i = 0; i < 30; i++) {
            verifyCode(sessionWithContact("+90532000" + String.format("%04d", i)), "000000", "10.0.0.9");
        }

        verifyCode(sessionWithContact(), "000000", "10.0.0.9")
                .andExpect(model().attribute("errorMessage", "Too many requests. Please try again in 10 minutes."));
    }

    @Test
    void correctCodeLogsInAndForgetsTheFailures() throws Exception {
        User user = new User();
        user.setRole(Role.OWNER);
        when(otpService.verifyCode(PHONE, "424242")).thenReturn(VerifyResult.success(user));
        MockHttpSession session = sessionWithContact();
        for (int i = 1; i <= 3; i++) {
            verifyCode(session, "000000", "10.0.0." + i);
        }

        verifyCode(session, "424242", "10.0.0.4").andExpect(redirectedUrl("/my/pets"));

        verify(sessionLoginService).loginAs(eq(user), any(), any());
        // The counter starts again: four more wrong codes are still not a lockout.
        for (int i = 1; i <= 4; i++) {
            verifyCode(sessionWithContact(), "000000", "10.0.1." + i)
                    .andExpect(model().attribute("errorMessage", "The code is invalid or has expired"));
        }
    }

    @Test
    void codeCopiedWithTheFullStopOrTypedInGroupsIsAccepted() throws Exception {
        User user = new User();
        user.setRole(Role.VET);
        when(otpService.verifyCode(PHONE, "353621")).thenReturn(VerifyResult.success(user));

        verifyCode(sessionWithContact(), "353621.", "10.0.0.1").andExpect(redirectedUrl("/vet"));
        verifyCode(sessionWithContact(), " 353 621 ", "10.0.0.2").andExpect(redirectedUrl("/vet"));
        verifyCode(sessionWithContact(), "353-621", "10.0.0.3").andExpect(redirectedUrl("/vet"));

        verify(otpService, times(3)).verifyCode(PHONE, "353621");
    }

    @Test
    void inputWithoutExactlySixDigitsIsAFormErrorAndTheCodeIsNotChecked() throws Exception {
        verifyCode(sessionWithContact(), "35362.", "10.0.0.1")
                .andExpect(view().name("login-verify"))
                .andExpect(model().attributeHasFieldErrors("verifyForm", "code"));
        verifyCode(sessionWithContact(), "code: 3536210", "10.0.0.2")
                .andExpect(model().attributeHasFieldErrors("verifyForm", "code"));

        verify(otpService, never()).verifyCode(anyString(), any());
    }

    // ---- helpers ----

    private ResultActions requestCode(MockHttpSession session, String contact, String address) throws Exception {
        return mockMvc.perform(post("/login").session(session).param("contact", contact).with(address(address)));
    }

    private ResultActions verifyCode(MockHttpSession session, String code, String address) throws Exception {
        return mockMvc.perform(post("/login/verify").session(session).param("code", code).with(address(address)));
    }

    private static MockHttpSession sessionWithContact() {
        return sessionWithContact(PHONE);
    }

    private static MockHttpSession sessionWithContact(String contact) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(LoginController.SESSION_CONTACT, contact);
        return session;
    }

    private static RequestPostProcessor address(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }
}
