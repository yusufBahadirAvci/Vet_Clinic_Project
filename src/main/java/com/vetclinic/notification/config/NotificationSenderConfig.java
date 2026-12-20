package com.vetclinic.notification.config;

import com.vetclinic.notification.EmailSender;
import com.vetclinic.notification.NotificationSender;
import com.vetclinic.notification.RetryingNotificationSender;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;

import java.time.Duration;

/**
 * Builds the e-mail sender: {@link EmailSender} wrapped in {@link RetryingNotificationSender}, so a short mail
 * server outage does not lose a login code or a reminder. {@code NotificationSenderFactory} still finds exactly
 * one sender per channel.
 */
@Configuration
public class NotificationSenderConfig {

    @Bean
    public NotificationSender emailNotificationSender(
            JavaMailSender mailSender,
            @Value("${vetclinic.notification.retry.max-attempts:3}") int maxAttempts,
            @Value("${vetclinic.notification.retry.initial-delay-ms:1000}") long initialDelayMs,
            @Value("${vetclinic.notification.retry.multiplier:2}") double multiplier) {
        return new RetryingNotificationSender(new EmailSender(mailSender), maxAttempts,
                Duration.ofMillis(initialDelayMs), multiplier, RetryingNotificationSender.Sleeper.THREAD_SLEEP);
    }
}
