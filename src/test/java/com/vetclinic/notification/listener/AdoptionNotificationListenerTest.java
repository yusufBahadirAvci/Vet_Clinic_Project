package com.vetclinic.notification.listener;

import com.vetclinic.adoption.domain.AdoptionApplication;
import com.vetclinic.adoption.domain.AdoptionListing;
import com.vetclinic.adoption.event.ApplicationRejectedEvent;
import com.vetclinic.adoption.event.PetAdoptedEvent;
import com.vetclinic.adoption.repository.AdoptionApplicationRepository;
import com.vetclinic.notification.AsyncNotificationDispatcher;
import com.vetclinic.notification.MessageTemplates;
import com.vetclinic.pet.domain.Pet;
import com.vetclinic.pet.domain.Species;
import com.vetclinic.pet.repository.PetRepository;
import com.vetclinic.user.domain.User;
import com.vetclinic.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.Optional;

import static com.vetclinic.support.TestData.owner;
import static com.vetclinic.support.TestData.pet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class AdoptionNotificationListenerTest {

    @Mock
    private PetRepository petRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private AdoptionApplicationRepository applicationRepository;
    @Mock
    private AsyncNotificationDispatcher dispatcher;

    private AdoptionNotificationListener listener;
    private User newOwner;
    private Pet pet;

    @BeforeEach
    void setUp() {
        listener = new AdoptionNotificationListener(petRepository, userRepository, applicationRepository, dispatcher,
                new MessageTemplates("http://localhost:8080"));
        newOwner = owner("Ayşe Yılmaz", "ayse@example.com");
        pet = pet("Pamuk", Species.CAT, newOwner);
    }

    @Test
    void welcomesTheNewOwnerThroughTheDispatcher() {
        when(petRepository.findById(5L)).thenReturn(Optional.of(pet));
        when(userRepository.findById(7L)).thenReturn(Optional.of(newOwner));

        listener.onPetAdopted(new PetAdoptedEvent(1L, 5L, 7L, false));

        verify(dispatcher).notifyUserAfterCommit(eq(newOwner), anyString(),
                eq("Congratulations! Pamuk is now yours. You can see the vaccination card at http://localhost:8080/login"));
    }

    @Test
    void aNewOwnerIsToldHowToLogIn() {
        when(petRepository.findById(5L)).thenReturn(Optional.of(pet));
        when(userRepository.findById(7L)).thenReturn(Optional.of(newOwner));

        listener.onPetAdopted(new PetAdoptedEvent(1L, 5L, 7L, true));

        verify(dispatcher).notifyUserAfterCommit(eq(newOwner), anyString(), contains("6-digit code"));
    }

    @Test
    void sendsNothingWhenThePetOrTheOwnerIsMissing() {
        when(petRepository.findById(5L)).thenReturn(Optional.empty());
        when(userRepository.findById(7L)).thenReturn(Optional.of(newOwner));

        listener.onPetAdopted(new PetAdoptedEvent(1L, 5L, 7L, false));

        verifyNoInteractions(dispatcher);
    }

    @Test
    void aDispatcherFailureNeverBreaksTheWelcomeHandler() {
        when(petRepository.findById(5L)).thenReturn(Optional.of(pet));
        when(userRepository.findById(7L)).thenReturn(Optional.of(newOwner));
        doThrow(new IllegalStateException("boom")).when(dispatcher).notifyUserAfterCommit(any(), any(), any());

        assertThatCode(() -> listener.onPetAdopted(new PetAdoptedEvent(1L, 5L, 7L, false)))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsPolitelyByEmailWhenTheApplicantHasOne() {
        when(applicationRepository.findById(3L)).thenReturn(Optional.of(application("mehmet@example.com", "+905321234567")));

        listener.onApplicationRejected(new ApplicationRejectedEvent(3L));

        verify(dispatcher).notifyContactAfterCommit(eq("mehmet@example.com"), anyString(), contains("Pamuk"));
    }

    @Test
    void rejectsByPhoneWhenTheApplicantHasNoEmail() {
        when(applicationRepository.findById(3L)).thenReturn(Optional.of(application(null, "+905321234567")));

        listener.onApplicationRejected(new ApplicationRejectedEvent(3L));

        verify(dispatcher).notifyContactAfterCommit(eq("+905321234567"), anyString(), contains("Pamuk"));
    }

    @Test
    void aRejectionFailureIsSwallowedAndLoggedMasked(CapturedOutput output) {
        when(applicationRepository.findById(3L)).thenReturn(Optional.of(application("mehmet@example.com", null)));
        doThrow(new IllegalStateException("failed for mehmet@example.com")).when(dispatcher)
                .notifyContactAfterCommit(any(), any(), any());

        assertThatCode(() -> listener.onApplicationRejected(new ApplicationRejectedEvent(3L)))
                .doesNotThrowAnyException();

        assertThat(output.getAll()).contains("m*****@example.com").doesNotContain("mehmet@example.com");
    }

    private AdoptionApplication application(String email, String phone) {
        AdoptionListing listing = new AdoptionListing();
        listing.setPet(pet);
        AdoptionApplication application = new AdoptionApplication();
        application.setListing(listing);
        application.setApplicantName("Mehmet Kaya");
        application.setApplicantEmail(email);
        application.setApplicantPhone(phone);
        return application;
    }
}
