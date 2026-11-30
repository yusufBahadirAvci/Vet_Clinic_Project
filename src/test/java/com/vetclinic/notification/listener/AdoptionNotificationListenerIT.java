package com.vetclinic.notification.listener;

import com.vetclinic.AbstractIntegrationTest;
import com.vetclinic.adoption.domain.AdoptionApplication;
import com.vetclinic.adoption.domain.AdoptionListing;
import com.vetclinic.adoption.domain.ApplicationStatus;
import com.vetclinic.adoption.domain.ListingStatus;
import com.vetclinic.adoption.event.ApplicationRejectedEvent;
import com.vetclinic.adoption.event.PetAdoptedEvent;
import com.vetclinic.adoption.repository.AdoptionApplicationRepository;
import com.vetclinic.adoption.repository.AdoptionListingRepository;
import com.vetclinic.notification.NotificationService;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Random;

import static com.vetclinic.support.TestData.listing;
import static com.vetclinic.support.TestData.owner;
import static com.vetclinic.support.TestData.pet;
import static com.vetclinic.support.TestData.vet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Publishes the events inside a real transaction. Not {@code @Transactional}: the listeners only run after a real
 * commit. The owner and applicant have a phone number only, so the real SMS path writes to {@code sms_outbox},
 * which shows that the listener's own new transaction is committed (CLAUDE.md rule 12).
 */
class AdoptionNotificationListenerIT extends AbstractIntegrationTest {

    @MockitoSpyBean
    private NotificationService notificationService;

    @Autowired
    private ApplicationEventPublisher publisher;
    @Autowired
    private TransactionTemplate transactionTemplate;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PetRepository petRepository;
    @Autowired
    private AdoptionListingRepository listingRepository;
    @Autowired
    private AdoptionApplicationRepository applicationRepository;
    @Autowired
    private SmsOutboxRepository smsOutboxRepository;

    private String phone;
    private User vet;
    private User newOwner;
    private Pet pet;
    private AdoptionListing listing;
    private AdoptionApplication application;

    @BeforeEach
    void setUp() {
        phone = "+90532" + String.format("%07d", new Random().nextInt(10_000_000));
        vet = userRepository.save(vet("Dr. Listener", "listener-vet-" + phone.substring(5) + "@example.com"));
        User phoneOnlyOwner = owner("Ayşe Yılmaz", null);
        phoneOnlyOwner.setPhone(phone);
        newOwner = userRepository.save(phoneOnlyOwner);
        pet = petRepository.save(pet("Pamuk", Species.CAT, newOwner));
        listing = listingRepository.save(listing(pet, vet, ListingStatus.ADOPTED));

        AdoptionApplication rejected = new AdoptionApplication();
        rejected.setListing(listing);
        rejected.setApplicantName("Mehmet Kaya");
        rejected.setApplicantPhone(phone);
        rejected.setKvkkConsent(true);
        rejected.setStatus(ApplicationStatus.REJECTED);
        application = applicationRepository.save(rejected);
    }

    @AfterEach
    void cleanUp() {
        smsOutboxRepository.deleteAll(messagesFor(phone));
        applicationRepository.delete(application);
        listingRepository.delete(listing);
        petRepository.delete(pet);
        userRepository.deleteAll(List.of(newOwner, vet));
    }

    @Test
    void welcomeMessageIsSentOnlyAfterCommit() {
        transactionTemplate.executeWithoutResult(status -> {
            publisher.publishEvent(new PetAdoptedEvent(listing.getId(), pet.getId(), newOwner.getId(), true));
            verifyNoInteractions(notificationService);   // still inside the transaction
        });

        verify(notificationService).notifyUser(any(User.class), anyString(), anyString());
        assertThat(messagesFor(phone)).singleElement().satisfies(sms -> {
            assertThat(sms.getMessage()).startsWith("Congratulations! Pamuk is now yours.");
            assertThat(sms.getMessage()).contains("/login");
            assertThat(sms.getMessage()).contains("6-digit code");   // a newly created owner is told how to log in
        });
    }

    @Test
    void existingOwnerIsNotToldHowToLogIn() {
        transactionTemplate.executeWithoutResult(status ->
                publisher.publishEvent(new PetAdoptedEvent(listing.getId(), pet.getId(), newOwner.getId(), false)));

        assertThat(messagesFor(phone)).singleElement()
                .satisfies(sms -> assertThat(sms.getMessage()).doesNotContain("6-digit code"));
    }

    @Test
    void nothingIsSentWhenTheTransactionRollsBack() {
        transactionTemplate.executeWithoutResult(status -> {
            publisher.publishEvent(new PetAdoptedEvent(listing.getId(), pet.getId(), newOwner.getId(), true));
            publisher.publishEvent(new ApplicationRejectedEvent(application.getId()));
            status.setRollbackOnly();
        });

        verifyNoInteractions(notificationService);
        assertThat(messagesFor(phone)).isEmpty();
    }

    @Test
    void rejectionMessageIsSentToTheApplicantAfterCommit() {
        transactionTemplate.executeWithoutResult(status -> {
            publisher.publishEvent(new ApplicationRejectedEvent(application.getId()));
            verifyNoInteractions(notificationService);
        });

        verify(notificationService).notifyContact(any(), anyString(), anyString());
        assertThat(messagesFor(phone)).singleElement().satisfies(sms -> {
            assertThat(sms.getMessage()).contains("Hello,").contains("Pamuk").doesNotContain("Mehmet Kaya");
            assertThat(sms.getMessage()).contains("could not approve your application");
        });
    }

    private List<SmsOutboxMessage> messagesFor(String number) {
        return smsOutboxRepository.findAll().stream().filter(m -> number.equals(m.getPhone())).toList();
    }
}
