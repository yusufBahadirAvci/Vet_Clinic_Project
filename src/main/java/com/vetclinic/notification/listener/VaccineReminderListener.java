package com.vetclinic.notification.listener;

import com.vetclinic.common.LogMasker;
import com.vetclinic.notification.AsyncNotificationDispatcher;
import com.vetclinic.notification.MessageTemplates;
import com.vetclinic.user.domain.User;
import com.vetclinic.vaccination.domain.Vaccination;
import com.vetclinic.vaccination.event.VaccineDueEvent;
import com.vetclinic.vaccination.repository.VaccineReminderRepository;
import com.vetclinic.vaccination.service.ReminderRunTally;
import com.vetclinic.vaccination.service.VaccineReminderJob;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * Handles a {@link VaccineDueEvent}: claims the reminder by setting {@code reminder_sent_at} (via the Clock; the
 * claim also re-checks that the dose is still the latest one and still due within the window), then
 * hands the message to the {@link AsyncNotificationDispatcher}, so the job (and the vet's web request) never waits
 * for SMTP.
 * <p>
 * The claim is one atomic update, so when two job runs overlap only the run that wins it queues a message: a
 * reminder is never queued twice. If the message cannot be sent later (the send fails or the queue is full), the
 * dispatcher calls back and the claim is released, so the next run tries again. Every failure is logged (masked) and
 * swallowed: it must not stop the other reminders.
 */
@Component
public class VaccineReminderListener {

    private static final Logger log = LoggerFactory.getLogger(VaccineReminderListener.class);

    private final VaccineReminderRepository reminderRepository;
    private final AsyncNotificationDispatcher dispatcher;
    private final MessageTemplates messageTemplates;
    private final Clock clock;

    public VaccineReminderListener(VaccineReminderRepository reminderRepository,
                                   AsyncNotificationDispatcher dispatcher, MessageTemplates messageTemplates,
                                   Clock clock) {
        this.reminderRepository = reminderRepository;
        this.dispatcher = dispatcher;
        this.messageTemplates = messageTemplates;
        this.clock = clock;
    }

    @EventListener
    public void onVaccineDue(VaccineDueEvent event) {
        Long id = event.vaccinationId();
        LocalDate today = LocalDate.now(clock);
        // 0 = already reminded by an earlier or a parallel run, or no longer due in the window / no longer the
        // latest dose (changed since the job listed it): nothing to send.
        if (reminderRepository.claim(id, OffsetDateTime.now(clock), today,
                today.plusDays(VaccineReminderJob.DAYS_AHEAD)) == 0) {
            return;
        }
        boolean counted = false;
        boolean queued = false;
        String masked = "unknown recipient";
        try {
            Vaccination vaccination = reminderRepository.findForReminder(id).orElse(null);
            if (vaccination != null && vaccination.getPet().getOwner().isActive()) {
                User owner = vaccination.getPet().getOwner();
                masked = mask(owner);
                MessageTemplates.Message message = messageTemplates.vaccineReminder(vaccination.getPet().getName(),
                        vaccination.getVaccine().getName(), vaccination.getNextDueDate());
                ReminderRunTally.recordQueued();
                counted = true;
                dispatcher.notifyUserAfterCommit(owner, message.subject(), message.body(), () -> giveBack(id));
                queued = true;
            }
        } catch (RuntimeException e) {
            // Exception messages can contain the address, so only the class name is logged.
            log.warn("Could not queue vaccination reminder {} for {} ({})", id, masked, e.getClass().getSimpleName());
        } finally {
            if (!queued) {
                if (counted) {
                    ReminderRunTally.recordUndone();
                }
                reminderRepository.release(id);
            }
        }
    }

    /** The message could not be sent: the reminder is open again. Runs on the sender's thread or the caller's. */
    private void giveBack(Long id) {
        reminderRepository.release(id);
        ReminderRunTally.recordUndone();   // only changes anything when called on the job's own thread
    }

    private static String mask(User user) {
        if (user.getEmail() != null && !user.getEmail().isBlank()) {
            return LogMasker.maskEmail(user.getEmail());
        }
        return LogMasker.maskPhone(user.getPhone());
    }
}
