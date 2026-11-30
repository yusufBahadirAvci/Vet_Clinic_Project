package com.vetclinic.vaccination.service;

import com.vetclinic.AbstractIntegrationTest;
import com.vetclinic.notification.listener.VaccineReminderListener;
import com.vetclinic.pet.domain.Pet;
import com.vetclinic.pet.domain.Species;
import com.vetclinic.pet.repository.PetRepository;
import com.vetclinic.user.domain.User;
import com.vetclinic.user.repository.UserRepository;
import com.vetclinic.vaccination.domain.Vaccination;
import com.vetclinic.vaccination.domain.Vaccine;
import com.vetclinic.vaccination.event.VaccineDueEvent;
import com.vetclinic.vaccination.repository.VaccinationRepository;
import com.vetclinic.vaccination.repository.VaccineRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;

import static com.vetclinic.support.TestData.owner;
import static com.vetclinic.support.TestData.pet;
import static com.vetclinic.support.TestData.vaccine;
import static com.vetclinic.support.TestData.vet;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The job against the real database with a fixed clock (today = 2026-11-30). The listener is replaced by a mock,
 * so the test sees exactly which events the job publishes and nothing is sent.
 */
@Transactional
@RecordApplicationEvents
class VaccineReminderJobTest extends AbstractIntegrationTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(Instant.parse("2026-11-30T06:00:00Z"), ZoneId.of("Europe/Istanbul"));
        }
    }

    @MockitoBean
    private VaccineReminderListener listener;

    @Autowired
    private VaccineReminderJob job;
    @Autowired
    private ApplicationEvents events;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PetRepository petRepository;
    @Autowired
    private VaccineRepository vaccineRepository;
    @Autowired
    private VaccinationRepository vaccinationRepository;

    private User vet;
    private User activeOwner;
    private Vaccine rabies;

    @BeforeEach
    void setUp() {
        vet = userRepository.save(vet("Dr. Test", "job-vet@example.com"));
        activeOwner = userRepository.save(owner("Active Owner", "job-owner@example.com"));
        rabies = vaccineRepository.save(vaccine("Job test rabies", Species.DOG));
    }

    @Test
    void selectsDosesDueFromTodayUpToSevenDaysAhead() {
        Vaccination today = dose(petOf(activeOwner), rabies, TODAY.minusDays(300), TODAY);
        Vaccination inSevenDays = dose(petOf(activeOwner), rabies, TODAY.minusDays(300), TODAY.plusDays(7));

        var result = job.run();

        assertThat(publishedIds()).containsExactlyInAnyOrder(today.getId(), inSevenDays.getId());
        assertThat(result.due()).isEqualTo(2);
    }

    @Test
    void doesNotSelectDayEightOrOverdueDoses() {
        dose(petOf(activeOwner), rabies, TODAY.minusDays(300), TODAY.plusDays(8));
        dose(petOf(activeOwner), rabies, TODAY.minusDays(400), TODAY.minusDays(1));

        var result = job.run();

        assertThat(publishedIds()).isEmpty();
        assertThat(result.due()).isZero();
        assertThat(result.summary()).isEqualTo("No reminders are due.");
    }

    @Test
    void doesNotSelectAReminderThatWasAlreadySent() {
        Vaccination sent = dose(petOf(activeOwner), rabies, TODAY.minusDays(300), TODAY.plusDays(3));
        sent.setReminderSentAt(OffsetDateTime.now(Clock.fixed(Instant.parse("2026-11-29T06:00:00Z"),
                ZoneId.of("Europe/Istanbul"))));
        vaccinationRepository.save(sent);

        job.run();

        assertThat(publishedIds()).isEmpty();
    }

    @Test
    void doesNotSelectAnOlderDoseWhenANewerDoseOfTheSameVaccineExists() {
        Pet pet = petOf(activeOwner);
        dose(pet, rabies, TODAY.minusDays(360), TODAY.plusDays(2));          // old dose, still "due" on paper
        Vaccination newer = dose(pet, rabies, TODAY.minusDays(2), TODAY.plusDays(363));

        job.run();

        assertThat(publishedIds()).isEmpty();
        assertThat(newer.getId()).isNotNull();
    }

    @Test
    void selectsTheLatestDoseOfEachVaccineSeparately() {
        Vaccine other = vaccineRepository.save(vaccine("Job test distemper", Species.DOG));
        Pet pet = petOf(activeOwner);
        dose(pet, rabies, TODAY.minusDays(360), TODAY.plusDays(2));
        Vaccination newerRabies = dose(pet, rabies, TODAY.minusDays(2), TODAY.plusDays(363));
        Vaccination distemper = dose(pet, other, TODAY.minusDays(300), TODAY.plusDays(4));

        job.run();

        assertThat(publishedIds()).containsExactly(distemper.getId());
        assertThat(newerRabies.getId()).isNotNull();
    }

    @Test
    void doesNotSelectAPetWithoutAnOwner() {
        dose(petOf(null), rabies, TODAY.minusDays(300), TODAY.plusDays(3));

        job.run();

        assertThat(publishedIds()).isEmpty();
    }

    @Test
    void doesNotSelectAPetWhoseOwnerIsInactive() {
        User inactive = owner("Inactive Owner", "job-inactive@example.com");
        inactive.setActive(false);
        userRepository.save(inactive);
        dose(petOf(inactive), rabies, TODAY.minusDays(300), TODAY.plusDays(3));

        job.run();

        assertThat(publishedIds()).isEmpty();
    }

    @Test
    void summaryDescribesHowManyRemindersThisRunQueued() {
        assertThat(new VaccineReminderJob.RunResult(3, 3).summary()).isEqualTo("3 reminders are being sent");
        assertThat(new VaccineReminderJob.RunResult(1, 1).summary()).isEqualTo("1 reminder is being sent");
        assertThat(new VaccineReminderJob.RunResult(3, 2).summary()).isEqualTo("2 reminders are being sent");
        assertThat(new VaccineReminderJob.RunResult(3, 0).summary())
                .isEqualTo("No new reminders: the due ones were already handled.");
        assertThat(new VaccineReminderJob.RunResult(0, 0).summary()).isEqualTo("No reminders are due.");
    }

    private List<Long> publishedIds() {
        return events.stream(VaccineDueEvent.class).map(VaccineDueEvent::vaccinationId).toList();
    }

    private Pet petOf(User owner) {
        return petRepository.save(pet("Pamuk", Species.DOG, owner));
    }

    private Vaccination dose(Pet pet, Vaccine vaccine, LocalDate administeredAt, LocalDate nextDueDate) {
        Vaccination vaccination = new Vaccination();
        vaccination.setPet(pet);
        vaccination.setVaccine(vaccine);
        vaccination.setAdministeredAt(administeredAt);
        vaccination.setNextDueDate(nextDueDate);
        vaccination.setVet(vet);
        return vaccinationRepository.save(vaccination);
    }
}
