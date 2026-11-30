package com.vetclinic.common.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Turns on {@code @Scheduled} methods. {@code vetclinic.reminders.enabled=false} (the test profile) switches the
 * whole scheduler off; the reminder job bean still exists, so the vet's "Send reminders now" button keeps working.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "vetclinic.reminders.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
