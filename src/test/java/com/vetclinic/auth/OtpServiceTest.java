package com.vetclinic.auth;

import com.vetclinic.auth.domain.OtpCode;
import com.vetclinic.auth.repository.OtpCodeRepository;
import com.vetclinic.common.ContactNormalizer;
import com.vetclinic.common.InvalidContactException;
import com.vetclinic.notification.AsyncNotificationDispatcher;
import com.vetclinic.notification.NotificationService;
import com.vetclinic.notification.domain.Channel;
import com.vetclinic.user.domain.Role;
import com.vetclinic.user.domain.User;
import com.vetclinic.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OtpServiceTest {

    private static final String EMAIL = "ayse@example.com";
    private static final String PHONE = "+905321234567";
    private static final String CODE = "123456";
    private static final String OTHER_CODE = "654321";

    /** A clock the test can move forward. */
    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-10-31T09:00:00Z");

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

    @Mock
    private OtpCodeRepository otpCodeRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private OtpCodeGenerator codeGenerator;
    @Mock
    private NotificationService notificationService;

    private final MutableClock clock = new MutableClock();
    /** Stands in for the otp_codes table; newest last. */
    private final List<OtpCode> stored = new ArrayList<>();
    private final PasswordEncoder passwordEncoder = spy(new BCryptPasswordEncoder());
    private OtpService service;
    private User user;

    @BeforeEach
    void setUp() {
        // Runnable::run sends at once on the calling thread, so the tests can see the message.
        service = new OtpService(otpCodeRepository, userRepository, new ContactNormalizer(), codeGenerator,
                passwordEncoder, new AsyncNotificationDispatcher(notificationService, Runnable::run, Runnable::run), clock);

        user = new User();
        user.setId(7L);
        user.setFullName("Ayse");
        user.setEmail(EMAIL);
        user.setPhone(PHONE);
        user.setRole(Role.OWNER);
        lenient().when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user));
        lenient().when(userRepository.findByPhone(PHONE)).thenReturn(Optional.of(user));

        lenient().when(otpCodeRepository.save(any(OtpCode.class))).thenAnswer(invocation -> {
            OtpCode otp = invocation.getArgument(0);
            if (!stored.contains(otp)) {
                otp.setId((long) stored.size() + 1);
                stored.add(otp);
            }
            return otp;
        });
        // The two conditional UPDATEs, as the database applies them.
        lenient().when(otpCodeRepository.takeAttempt(any(), anyInt())).thenAnswer(invocation -> {
            OtpCode otp = storedById(invocation.getArgument(0));
            if (otp.getAttemptCount() >= (int) invocation.getArgument(1)) {
                return 0;
            }
            otp.setAttemptCount(otp.getAttemptCount() + 1);
            return 1;
        });
        lenient().when(otpCodeRepository.markUsed(any(), any())).thenAnswer(invocation -> {
            OtpCode otp = storedById(invocation.getArgument(0));
            if (otp.getUsedAt() != null) {
                return 0;
            }
            otp.setUsedAt(invocation.getArgument(1));
            return 1;
        });
        lenient().when(otpCodeRepository.findAllByUserIdAndUsedAtIsNull(7L))
                .thenAnswer(invocation -> stored.stream().filter(o -> o.getUsedAt() == null).toList());
        lenient().when(otpCodeRepository.findTopByDestinationOrderByCreatedAtDesc(any())).thenAnswer(invocation ->
                stored.stream().filter(o -> o.getDestination().equals(invocation.getArgument(0)))
                        .reduce((first, second) -> second));
        lenient().when(codeGenerator.generate()).thenReturn(CODE);
    }

    @Test
    void correctCodeReturnsTheUser() {
        service.requestCode(EMAIL);

        VerifyResult result = service.verifyCode(EMAIL, CODE);

        assertThat(result.status()).isEqualTo(VerifyResult.Status.SUCCESS);
        assertThat(result.user()).isSameAs(user);
        assertThat(stored.get(0).getUsedAt()).isNotNull();
    }

    @Test
    void rawContactIsNormalizedOnBothSides() {
        service.requestCode("  Ayse@Example.COM ");

        assertThat(service.verifyCode("AYSE@example.com", CODE).isSuccess()).isTrue();
    }

    @Test
    void codeIsRejectedAfterFiveMinutesAndOneSecond() {
        service.requestCode(EMAIL);
        clock.advance(Duration.ofMinutes(5).plusSeconds(1));

        assertThat(service.verifyCode(EMAIL, CODE)).isEqualTo(VerifyResult.INVALID);
    }

    @Test
    void codeIsStillAcceptedJustBeforeItExpires() {
        service.requestCode(EMAIL);
        clock.advance(Duration.ofMinutes(4).plusSeconds(59));

        assertThat(service.verifyCode(EMAIL, CODE).isSuccess()).isTrue();
    }

    @Test
    void usedCodeCannotBeUsedTwice() {
        service.requestCode(EMAIL);
        assertThat(service.verifyCode(EMAIL, CODE).isSuccess()).isTrue();

        assertThat(service.verifyCode(EMAIL, CODE)).isEqualTo(VerifyResult.INVALID);
    }

    @Test
    void wrongCodeIncreasesTheAttemptCountAndReturnsInvalid() {
        service.requestCode(EMAIL);

        assertThat(service.verifyCode(EMAIL, "000000")).isEqualTo(VerifyResult.INVALID);

        assertThat(stored.get(0).getAttemptCount()).isEqualTo(1);
        assertThat(stored.get(0).getUsedAt()).isNull();
    }

    @Test
    void fiveWrongAttemptsLockTheCodeEvenForTheCorrectCode() {
        service.requestCode(EMAIL);

        for (int i = 1; i <= 4; i++) {
            assertThat(service.verifyCode(EMAIL, "000000")).isEqualTo(VerifyResult.INVALID);
        }
        assertThat(service.verifyCode(EMAIL, "000000")).isEqualTo(VerifyResult.LOCKED);

        assertThat(stored.get(0).getAttemptCount()).isEqualTo(5);
        assertThat(service.verifyCode(EMAIL, CODE)).isEqualTo(VerifyResult.LOCKED);
    }

    @Test
    void requestingANewCodeInvalidatesTheOldOne() {
        service.requestCode(EMAIL);
        when(codeGenerator.generate()).thenReturn(OTHER_CODE);
        service.requestCode(EMAIL);

        assertThat(stored).hasSize(2);
        assertThat(stored.get(0).getUsedAt()).isNotNull();
        assertThat(service.verifyCode(EMAIL, CODE)).isEqualTo(VerifyResult.INVALID);
        assertThat(service.verifyCode(EMAIL, OTHER_CODE).isSuccess()).isTrue();
    }

    @Test
    void unknownUserGetsNothingAndNothingIsSent() {
        when(userRepository.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

        String contact = service.requestCode("nobody@example.com");

        assertThat(contact).isEqualTo("nobody@example.com");
        verifyNoInteractions(notificationService);
        assertThat(stored).isEmpty();
    }

    @Test
    void inactiveUserGetsNothingAndNothingIsSent() {
        user.setActive(false);

        service.requestCode(EMAIL);

        verifyNoInteractions(notificationService);
        assertThat(stored).isEmpty();
    }

    @Test
    void userDeactivatedAfterRequestingACodeCannotVerifyIt() {
        service.requestCode(EMAIL);
        user.setActive(false);

        assertThat(service.verifyCode(EMAIL, CODE)).isEqualTo(VerifyResult.INVALID);
    }

    @Test
    void invalidContactIsRejected() {
        assertThatThrownBy(() -> service.requestCode("not a contact @"))
                .isInstanceOf(InvalidContactException.class);
        assertThatThrownBy(() -> service.requestCode("12345"))
                .isInstanceOf(InvalidContactException.class);

        verifyNoInteractions(notificationService);
    }

    @Test
    void verifyWithAnInvalidContactOrUnknownDestinationIsInvalid() {
        assertThat(service.verifyCode("12345", CODE)).isEqualTo(VerifyResult.INVALID);
        assertThat(service.verifyCode(EMAIL, CODE)).isEqualTo(VerifyResult.INVALID);
    }

    @Test
    void theDatabaseNeverStoresThePlainCode() {
        service.requestCode(EMAIL);

        OtpCode otp = stored.get(0);
        assertThat(otp.getCodeHash()).isNotEqualTo(CODE).doesNotContain(CODE);
        assertThat(new BCryptPasswordEncoder().matches(CODE, otp.getCodeHash())).isTrue();
    }

    @Test
    void emailInputUsesTheEmailChannelAndTheMessageContainsTheCode() {
        service.requestCode(EMAIL);

        assertThat(stored.get(0).getChannel()).isEqualTo(Channel.EMAIL);
        assertThat(stored.get(0).getDestination()).isEqualTo(EMAIL);
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(notificationService).notifyContact(eq(EMAIL), eq(OtpService.SUBJECT), body.capture());
        assertThat(body.getValue()).isEqualTo(
                "Your VetClinic verification code:\n\n123456\n\nIt is valid for 5 minutes. Do not share it with anyone.");
    }

    @Test
    void theCodeStandsAloneOnItsOwnLineSoADoubleClickSelectsOnlyTheDigits() {
        assertThat(OtpService.message("353621").lines()).contains("353621");
    }

    @Test
    void phoneInputUsesTheSmsChannelAndIsNormalized() {
        service.requestCode("0532 123 45 67");

        assertThat(stored.get(0).getChannel()).isEqualTo(Channel.SMS);
        assertThat(stored.get(0).getDestination()).isEqualTo(PHONE);
        verify(notificationService).notifyContact(eq(PHONE), any(), any());
    }

    @Test
    void codeExpiresFiveMinutesAfterTheRequest() {
        service.requestCode(EMAIL);

        assertThat(stored.get(0).getExpiresAt().toInstant()).isEqualTo(clock.instant().plus(Duration.ofMinutes(5)));
    }

    // ---- no timing difference between known and unknown contacts ----

    @Test
    void verifyingAnUnknownContactSpendsOneBcryptCheckLikeAKnownOne() {
        when(userRepository.findByEmail("nobody@example.com")).thenReturn(Optional.empty());
        clearInvocations(passwordEncoder);

        assertThat(service.verifyCode("nobody@example.com", "000000")).isEqualTo(VerifyResult.INVALID);

        verify(passwordEncoder, times(1)).matches(any(), any());
    }

    @Test
    void verifyingAKnownContactWithAWrongCodeAlsoSpendsOneBcryptCheck() {
        service.requestCode(EMAIL);
        clearInvocations(passwordEncoder);

        service.verifyCode(EMAIL, "000000");

        verify(passwordEncoder, times(1)).matches(any(), any());
    }

    @Test
    void verifyingAnExpiredCodeStillSpendsOneBcryptCheck() {
        service.requestCode(EMAIL);
        clock.advance(Duration.ofMinutes(6));
        clearInvocations(passwordEncoder);

        service.verifyCode(EMAIL, CODE);

        verify(passwordEncoder, times(1)).matches(any(), any());
    }

    @Test
    void requestingACodeForAnUnknownContactSpendsOneBcryptCheck() {
        when(userRepository.findByEmail("nobody@example.com")).thenReturn(Optional.empty());
        clearInvocations(passwordEncoder);

        service.requestCode("nobody@example.com");

        verify(passwordEncoder, times(1)).matches(any(), any());
    }

    // ---- sending is in the background ----

    @Test
    void aFailingSendDoesNotChangeTheOutcomeOfRequestingACode() {
        doThrow(new IllegalStateException("smtp is down")).when(notificationService).notifyContact(any(), any(), any());

        assertThat(service.requestCode(EMAIL)).isEqualTo(EMAIL);

        assertThat(stored).hasSize(1);
    }

    @Test
    void theRequestOnlyQueuesTheSend() {
        List<Runnable> queue = new ArrayList<>();
        OtpService queued = new OtpService(otpCodeRepository, userRepository, new ContactNormalizer(), codeGenerator,
                passwordEncoder, new AsyncNotificationDispatcher(notificationService, queue::add, queue::add), clock);

        queued.requestCode(EMAIL);

        verifyNoInteractions(notificationService);
        assertThat(queue).hasSize(1);
        queue.get(0).run();
        verify(notificationService).notifyContact(eq(EMAIL), eq(OtpService.SUBJECT), any());
    }

    // ---- attempts and single use are decided by the database ----

    @Test
    void aCodeThatAnotherRequestUsedFirstIsRefused() {
        service.requestCode(EMAIL);
        doReturn(0).when(otpCodeRepository).markUsed(any(), any());

        assertThat(service.verifyCode(EMAIL, CODE)).isEqualTo(VerifyResult.INVALID);
    }

    @Test
    void whenTheDatabaseHasNoAttemptLeftTheCodeIsNotComparedEvenIfItIsCorrect() {
        service.requestCode(EMAIL);
        doReturn(0).when(otpCodeRepository).takeAttempt(any(), anyInt());
        clearInvocations(passwordEncoder);

        assertThat(service.verifyCode(EMAIL, CODE)).isEqualTo(VerifyResult.LOCKED);

        // Only the dummy check ran, the stored hash was never compared.
        verify(passwordEncoder, times(1)).matches(any(), any());
        assertThat(stored.get(0).getUsedAt()).isNull();
    }

    private OtpCode storedById(Long id) {
        return stored.stream().filter(o -> id.equals(o.getId())).findFirst().orElseThrow();
    }
}
