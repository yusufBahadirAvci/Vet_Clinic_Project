package com.vetclinic.notification.listener;

import com.vetclinic.notification.AsyncNotificationDispatcher;
import com.vetclinic.notification.MessageTemplates;
import com.vetclinic.pet.domain.Pet;
import com.vetclinic.pet.domain.Species;
import com.vetclinic.user.domain.User;
import com.vetclinic.vaccination.domain.Vaccination;
import com.vetclinic.vaccination.domain.Vaccine;
import com.vetclinic.vaccination.event.VaccineDueEvent;
import com.vetclinic.vaccination.repository.VaccineReminderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Optional;

import static com.vetclinic.support.TestData.owner;
import static com.vetclinic.support.TestData.pet;
import static com.vetclinic.support.TestData.vaccine;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class VaccineReminderListenerTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-30T06:00:00Z"), ZoneId.of("Europe/Istanbul"));
    private static final OffsetDateTime NOW = OffsetDateTime.now(CLOCK);
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);
    private static final LocalDate WINDOW_END = TODAY.plusDays(7);

    @Mock
    private VaccineReminderRepository reminderRepository;
    @Mock
    private AsyncNotificationDispatcher dispatcher;

    private VaccineReminderListener listener;
    private User owner;

    @BeforeEach
    void setUp() {
        listener = new VaccineReminderListener(reminderRepository, dispatcher,
                new MessageTemplates("http://localhost:8080"), CLOCK);
        owner = owner("Ayşe Yılmaz", "ayse@example.com");
        owner.setId(7L);
    }

    @Test
    void claimsTheReminderWithTheClockAndQueuesTheMessage() {
        when(reminderRepository.claim(1L, NOW, TODAY, WINDOW_END)).thenReturn(1);
        when(reminderRepository.findForReminder(1L)).thenReturn(Optional.of(dose(LocalDate.of(2026, 12, 5))));

        listener.onVaccineDue(new VaccineDueEvent(1L));

        verify(dispatcher).notifyUserAfterCommit(any(User.class), anyString(), anyString(), any(Runnable.class));
        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(dispatcher).notifyUserAfterCommit(any(User.class), subject.capture(), body.capture(), any(Runnable.class));
        assertThat(subject.getValue()).isEqualTo("Vaccination reminder for Pamuk");
        assertThat(body.getValue()).isEqualTo(
                "Pamuk's Rabies vaccination is due on 05 Dec 2026. Please contact the clinic to book an appointment.");
        verify(reminderRepository, never()).release(any());
    }

    @Test
    void queuesNothingWhenAnotherRunAlreadyClaimedTheReminder() {
        when(reminderRepository.claim(1L, NOW, TODAY, WINDOW_END)).thenReturn(0);

        listener.onVaccineDue(new VaccineDueEvent(1L));

        verifyNoInteractions(dispatcher);
        verify(reminderRepository, never()).release(any());
        verify(reminderRepository, never()).findForReminder(any());
    }

    @Test
    void aSendFailureReportedByTheDispatcherReleasesTheClaim() {
        when(reminderRepository.claim(1L, NOW, TODAY, WINDOW_END)).thenReturn(1);
        when(reminderRepository.findForReminder(1L)).thenReturn(Optional.of(dose(LocalDate.of(2026, 12, 5))));
        listener.onVaccineDue(new VaccineDueEvent(1L));
        ArgumentCaptor<Runnable> onFailure = ArgumentCaptor.forClass(Runnable.class);
        verify(dispatcher).notifyUserAfterCommit(any(User.class), anyString(), anyString(), onFailure.capture());
        verify(reminderRepository, never()).release(any());   // not released while the send is still pending

        onFailure.getValue().run();

        verify(reminderRepository).release(1L);
    }

    @Test
    void anExceptionWhileQueuingIsSwallowedLoggedMaskedAndTheClaimReleased(CapturedOutput output) {
        when(reminderRepository.claim(1L, NOW, TODAY, WINDOW_END)).thenReturn(1);
        when(reminderRepository.findForReminder(1L)).thenReturn(Optional.of(dose(LocalDate.of(2026, 12, 5))));
        doThrow(new IllegalStateException("failed for ayse@example.com")).when(dispatcher)
                .notifyUserAfterCommit(any(User.class), anyString(), anyString(), any(Runnable.class));

        assertThatCode(() -> listener.onVaccineDue(new VaccineDueEvent(1L))).doesNotThrowAnyException();

        verify(reminderRepository).release(1L);
        assertThat(output.getAll()).contains("a***@example.com").contains("IllegalStateException");
        assertThat(output.getAll()).doesNotContain("ayse@example.com");
    }

    @Test
    void releasesTheClaimWhenTheOwnerIsNoLongerActive() {
        owner.setActive(false);
        when(reminderRepository.claim(1L, NOW, TODAY, WINDOW_END)).thenReturn(1);
        when(reminderRepository.findForReminder(1L)).thenReturn(Optional.of(dose(LocalDate.of(2026, 12, 5))));

        listener.onVaccineDue(new VaccineDueEvent(1L));

        verifyNoInteractions(dispatcher);
        verify(reminderRepository).release(1L);
    }

    @Test
    void releasesTheClaimWhenTheRecordCannotBeLoaded() {
        when(reminderRepository.claim(1L, NOW, TODAY, WINDOW_END)).thenReturn(1);
        when(reminderRepository.findForReminder(1L)).thenReturn(Optional.empty());

        listener.onVaccineDue(new VaccineDueEvent(1L));

        verifyNoInteractions(dispatcher);
        verify(reminderRepository).release(1L);
    }

    private Vaccination dose(LocalDate dueDate) {
        Pet pet = pet("Pamuk", Species.DOG, owner);
        Vaccine vaccine = vaccine("Rabies", Species.DOG);
        Vaccination vaccination = new Vaccination();
        vaccination.setPet(pet);
        vaccination.setVaccine(vaccine);
        vaccination.setNextDueDate(dueDate);
        return vaccination;
    }
}
