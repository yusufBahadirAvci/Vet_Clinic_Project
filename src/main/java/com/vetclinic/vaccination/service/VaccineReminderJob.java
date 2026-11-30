package com.vetclinic.vaccination.service;

import com.vetclinic.vaccination.event.VaccineDueEvent;
import com.vetclinic.vaccination.repository.VaccineReminderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

/**
 * Finds the vaccinations that are due within the next 7 days and announces each one with a
 * {@link VaccineDueEvent} (Observer). The job sends nothing itself; {@code VaccineReminderListener} does.
 */
@Service
public class VaccineReminderJob {

    public static final int DAYS_AHEAD = 7;

    private static final Logger log = LoggerFactory.getLogger(VaccineReminderJob.class);

    private final VaccineReminderRepository reminderRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    public VaccineReminderJob(VaccineReminderRepository reminderRepository, ApplicationEventPublisher eventPublisher,
                              Clock clock) {
        this.reminderRepository = reminderRepository;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
    }

    /** Runs every day at 09:00 clinic time. Not scheduled when {@code vetclinic.reminders.enabled=false}. */
    @Scheduled(cron = "0 0 9 * * *", zone = "Europe/Istanbul")
    public void runScheduled() {
        RunResult result = run();
        log.info("Vaccine reminder job finished: {} due, {} queued", result.due(), result.queued());
    }

    /**
     * Publishes one event per due vaccination. The listener handles each event on this thread: it claims the
     * reminder (only one of several overlapping runs wins) and queues the message for a background sender. The result
     * counts the reminders this run claimed itself, not the ones another run handled. Safe to run twice at the same
     * time.
     */
    public RunResult run() {
        LocalDate today = LocalDate.now(clock);
        List<Long> ids = reminderRepository.findIdsToRemind(today, today.plusDays(DAYS_AHEAD));
        ReminderRunTally.begin();
        int queued;
        try {
            ids.forEach(id -> eventPublisher.publishEvent(new VaccineDueEvent(id)));
        } finally {
            queued = ReminderRunTally.end();
        }
        return new RunResult(ids.size(), queued);
    }

    /**
     * @param due    how many vaccinations were due when the run looked
     * @param queued how many of them this run claimed and handed to the background sender; the rest were claimed by
     *               another run at the same moment, or were not eligible any more
     */
    public record RunResult(int due, int queued) {

        /** Flash message for the vet panel. The message itself is sent in the background. */
        public String summary() {
            if (due == 0) {
                return "No reminders are due.";
            }
            if (queued == 0) {
                return "No new reminders: the due ones were already handled.";
            }
            return queued == 1 ? "1 reminder is being sent" : queued + " reminders are being sent";
        }
    }
}
