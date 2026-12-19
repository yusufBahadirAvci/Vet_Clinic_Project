package com.vetclinic.auth;

import com.vetclinic.auth.domain.OtpCode;
import com.vetclinic.auth.repository.OtpCodeRepository;
import com.vetclinic.common.ContactNormalizer;
import com.vetclinic.common.ContactType;
import com.vetclinic.common.InvalidContactException;
import com.vetclinic.common.LogMasker;
import com.vetclinic.notification.AsyncNotificationDispatcher;
import com.vetclinic.notification.domain.Channel;
import com.vetclinic.user.domain.User;
import com.vetclinic.user.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/** Issues and verifies one-time login codes. Neither the code nor a full contact is ever logged. */
@Service
public class OtpService {

    static final Duration VALIDITY = Duration.ofMinutes(5);
    static final int MAX_ATTEMPTS = 5;
    static final String SUBJECT = "Your VetClinic verification code";

    private static final Logger log = LoggerFactory.getLogger(OtpService.class);

    private final OtpCodeRepository otpCodeRepository;
    private final UserRepository userRepository;
    private final ContactNormalizer contactNormalizer;
    private final OtpCodeGenerator codeGenerator;
    private final PasswordEncoder passwordEncoder;
    private final AsyncNotificationDispatcher notificationDispatcher;
    /** A real BCrypt hash that no code matches; checked for unknown contacts so they take as long as known ones. */
    private final String dummyHash;
    private final Clock clock;

    public OtpService(OtpCodeRepository otpCodeRepository, UserRepository userRepository,
                      ContactNormalizer contactNormalizer, OtpCodeGenerator codeGenerator,
                      PasswordEncoder passwordEncoder, AsyncNotificationDispatcher notificationDispatcher,
                      Clock clock) {
        this.otpCodeRepository = otpCodeRepository;
        this.userRepository = userRepository;
        this.contactNormalizer = contactNormalizer;
        this.codeGenerator = codeGenerator;
        this.passwordEncoder = passwordEncoder;
        this.notificationDispatcher = notificationDispatcher;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
        this.clock = clock;
    }

    /**
     * Sends a new code to the given e-mail or phone. Does nothing when no active user has that contact,
     * so the caller cannot tell whether the contact is registered.
     *
     * @return the normalized contact (also returned for unknown users)
     * @throws InvalidContactException if the input is not a valid e-mail address or mobile number
     */
    @Transactional
    public String requestCode(String rawContact) {
        String contact = contactNormalizer.normalize(rawContact);
        ContactType type = contactNormalizer.detectType(contact);

        Optional<User> found = findUser(contact, type).filter(User::isActive);
        if (found.isEmpty()) {
            burnHashTime("000000");
            log.info("OTP requested for an unknown or inactive contact {}", mask(contact, type));
            return contact;
        }
        User user = found.get();
        OffsetDateTime now = OffsetDateTime.now(clock);

        for (OtpCode old : otpCodeRepository.findAllByUserIdAndUsedAtIsNull(user.getId())) {
            old.setUsedAt(now);
        }

        String code = codeGenerator.generate();
        OtpCode otp = new OtpCode();
        otp.setUser(user);
        otp.setChannel(type == ContactType.EMAIL ? Channel.EMAIL : Channel.SMS);
        otp.setDestination(contact);
        otp.setCodeHash(passwordEncoder.encode(code));
        otp.setExpiresAt(now.plus(VALIDITY));
        otpCodeRepository.save(otp);

        // Sent in the background after the commit: the response does not wait for SMTP and a send error cannot
        // change it (an unknown contact has no send at all, so a visible difference would reveal the account).
        notificationDispatcher.notifyContactAfterCommit(contact, SUBJECT, message(code));
        log.info("OTP queued for {}", mask(contact, type));
        return contact;
    }

    /**
     * Never throws for a wrong code: the used-up attempt must be committed.
     * <p>
     * One attempt is taken with a conditional UPDATE <em>before</em> the code is compared, so parallel guesses
     * cannot all be checked against a code that is already out of attempts; and the code is marked as used with a
     * conditional UPDATE, so it can log in only once. Every path that does not reach the comparison still spends
     * one BCrypt check on a dummy hash, so a contact without an account takes as long as one with an account.
     */
    @Transactional
    public VerifyResult verifyCode(String rawContact, String code) {
        String contact;
        ContactType type;
        try {
            contact = contactNormalizer.normalize(rawContact);
            type = contactNormalizer.detectType(contact);
        } catch (InvalidContactException e) {
            return VerifyResult.INVALID;
        }

        Optional<User> user = findUser(contact, type).filter(User::isActive);
        Optional<OtpCode> latest = otpCodeRepository.findTopByDestinationOrderByCreatedAtDesc(contact);
        if (user.isEmpty() || latest.isEmpty()) {
            burnHashTime(code);
            return VerifyResult.INVALID;
        }
        OtpCode otp = latest.get();
        if (otp.getAttemptCount() >= MAX_ATTEMPTS) {
            burnHashTime(code);
            return VerifyResult.LOCKED;
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        if (otp.getUsedAt() != null || !now.isBefore(otp.getExpiresAt())) {
            burnHashTime(code);
            return VerifyResult.INVALID;
        }
        int attemptsBefore = otp.getAttemptCount();
        if (otpCodeRepository.takeAttempt(otp.getId(), MAX_ATTEMPTS) == 0) {
            burnHashTime(code);
            return VerifyResult.LOCKED;
        }

        if (code == null || !passwordEncoder.matches(code, otp.getCodeHash())) {
            if (attemptsBefore + 1 >= MAX_ATTEMPTS) {
                log.warn("OTP locked after {} wrong attempts for {}", MAX_ATTEMPTS, mask(contact, type));
                return VerifyResult.LOCKED;
            }
            return VerifyResult.INVALID;
        }
        if (otpCodeRepository.markUsed(otp.getId(), now) == 0) {
            return VerifyResult.INVALID;
        }
        return VerifyResult.success(user.get());
    }

    /**
     * The code stands on its own line without punctuation, so a double-click selects only the digits
     * (e-mail and SMS use the same text).
     */
    static String message(String code) {
        return "Your VetClinic verification code:\n\n" + code
                + "\n\nIt is valid for 5 minutes. Do not share it with anyone.";
    }

    private void burnHashTime(String code) {
        passwordEncoder.matches(code == null ? "" : code, dummyHash);
    }

    private Optional<User> findUser(String contact, ContactType type) {
        return type == ContactType.EMAIL ? userRepository.findByEmail(contact) : userRepository.findByPhone(contact);
    }

    private static String mask(String contact, ContactType type) {
        return type == ContactType.EMAIL ? LogMasker.maskEmail(contact) : LogMasker.maskPhone(contact);
    }
}
