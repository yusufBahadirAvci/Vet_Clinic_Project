package com.vetclinic.notification.listener;

import com.vetclinic.adoption.domain.AdoptionApplication;
import com.vetclinic.adoption.event.ApplicationRejectedEvent;
import com.vetclinic.adoption.event.PetAdoptedEvent;
import com.vetclinic.adoption.repository.AdoptionApplicationRepository;
import com.vetclinic.common.LogMasker;
import com.vetclinic.notification.MessageTemplates;
import com.vetclinic.notification.AsyncNotificationDispatcher;
import com.vetclinic.pet.domain.Pet;
import com.vetclinic.pet.repository.PetRepository;
import com.vetclinic.user.domain.User;
import com.vetclinic.user.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Messages sent after an adoption decision has been committed. Each handler runs in a new transaction
 * (CLAUDE.md rule 12) and only looks up the data and queues the message with the {@link AsyncNotificationDispatcher}:
 * the dispatcher sends it in the background once this handler's transaction has committed, so the vet's web request
 * never waits for SMTP. A failure is logged (masked) and swallowed: the decision itself is already saved.
 */
@Component
public class AdoptionNotificationListener {

    private static final Logger log = LoggerFactory.getLogger(AdoptionNotificationListener.class);

    private final PetRepository petRepository;
    private final UserRepository userRepository;
    private final AdoptionApplicationRepository applicationRepository;
    private final AsyncNotificationDispatcher dispatcher;
    private final MessageTemplates messageTemplates;

    public AdoptionNotificationListener(PetRepository petRepository, UserRepository userRepository,
                                        AdoptionApplicationRepository applicationRepository,
                                        AsyncNotificationDispatcher dispatcher, MessageTemplates messageTemplates) {
        this.petRepository = petRepository;
        this.userRepository = userRepository;
        this.applicationRepository = applicationRepository;
        this.dispatcher = dispatcher;
        this.messageTemplates = messageTemplates;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onPetAdopted(PetAdoptedEvent event) {
        try {
            Pet pet = petRepository.findById(event.petId()).orElse(null);
            User newOwner = userRepository.findById(event.newOwnerId()).orElse(null);
            if (pet == null || newOwner == null) {
                log.warn("Welcome message skipped: pet {} or owner {} not found", event.petId(), event.newOwnerId());
                return;
            }
            MessageTemplates.Message message = messageTemplates.petAdopted(pet.getName(), event.newOwnerCreated());
            dispatcher.notifyUserAfterCommit(newOwner, message.subject(), message.body());
        } catch (RuntimeException e) {
            log.warn("Could not send the welcome message for pet {} ({})", event.petId(), e.getClass().getSimpleName());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onApplicationRejected(ApplicationRejectedEvent event) {
        String masked = "unknown recipient";
        try {
            AdoptionApplication application = applicationRepository.findById(event.applicationId()).orElse(null);
            if (application == null) {
                log.warn("Rejection message skipped: application {} not found", event.applicationId());
                return;
            }
            boolean hasEmail = application.getApplicantEmail() != null && !application.getApplicantEmail().isBlank();
            String contact = hasEmail ? application.getApplicantEmail() : application.getApplicantPhone();
            masked = hasEmail ? LogMasker.maskEmail(contact) : LogMasker.maskPhone(contact);
            MessageTemplates.Message message = messageTemplates.applicationRejected(
                    application.getListing().getPet().getName());
            dispatcher.notifyContactAfterCommit(contact, message.subject(), message.body());
        } catch (RuntimeException e) {
            log.warn("Could not send the rejection message for application {} to {} ({})",
                    event.applicationId(), masked, e.getClass().getSimpleName());
        }
    }
}
