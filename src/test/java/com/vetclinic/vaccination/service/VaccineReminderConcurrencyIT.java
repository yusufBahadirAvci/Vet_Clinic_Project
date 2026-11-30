package com.vetclinic.vaccination.service;

import com.vetclinic.AbstractIntegrationTest;
import com.vetclinic.notification.NotificationService;
import com.vetclinic.pet.domain.Pet;
import com.vetclinic.pet.domain.Species;
import com.vetclinic.pet.repository.PetRepository;
import com.vetclinic.user.domain.User;
import com.vetclinic.user.repository.UserRepository;
import com.vetclinic.vaccination.domain.Vaccination;
import com.vetclinic.vaccination.domain.Vaccine;
import com.vetclinic.vaccination.repository.VaccinationRepository;
import com.vetclinic.vaccination.repository.VaccineReminderRepository;
import com.vetclinic.vaccination.repository.VaccineRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.vetclinic.support.TestData.owner;
import static com.vetclinic.support.TestData.pet;
import static com.vetclinic.support.TestData.vaccine;
import static com.vetclinic.support.TestData.vet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Two job runs at the same moment against the real database. Not {@code @Transactional}: the runs use their own
 * threads and connections, so the test data has to be committed (and is deleted again in {@link #cleanUp()}).
 */
class VaccineReminderConcurrencyIT extends AbstractIntegrationTest {

    @MockitoSpyBean
    private NotificationService notificationService;

    @Autowired
    private VaccineReminderJob job;
    @Autowired
    private Clock clock;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PetRepository petRepository;
    @Autowired
    private VaccineRepository vaccineRepository;
    @Autowired
    private VaccinationRepository vaccinationRepository;
    @Autowired
    private VaccineReminderRepository reminderRepository;

    private final List<User> users = new ArrayList<>();
    private final List<Pet> pets = new ArrayList<>();
    private final List<Vaccination> vaccinations = new ArrayList<>();
    private Vaccine vaccine;

    @BeforeEach
    void setUp() {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        User vet = save(vet("Dr. Parallel", "parallel-vet-" + unique + "@example.com"));
        vaccine = vaccineRepository.save(vaccine("Parallel rabies " + unique, Species.DOG));
        LocalDate today = LocalDate.now(clock);
        for (int i = 0; i < 4; i++) {
            User owner = save(owner("Owner " + i, "parallel-" + i + "-" + unique + "@example.com"));
            Pet pet = petRepository.save(pet("Pet " + i, Species.DOG, owner));
            pets.add(pet);
            Vaccination v = new Vaccination();
            v.setPet(pet);
            v.setVaccine(vaccine);
            v.setAdministeredAt(today.minusDays(300));
            v.setNextDueDate(today.plusDays(3));
            v.setVet(vet);
            vaccinations.add(vaccinationRepository.save(v));
        }
        // A slow send keeps both runs inside the send at the same time.
        doAnswer(invocation -> {
            Thread.sleep(50);
            return null;
        }).when(notificationService).notifyUser(any(), anyString(), anyString());
    }

    @AfterEach
    void cleanUp() {
        vaccinationRepository.deleteAll(vaccinations);
        petRepository.deleteAll(pets);
        vaccineRepository.delete(vaccine);
        userRepository.deleteAll(users);
    }

    @Test
    void twoOverlappingRunsSendEachReminderOnceAndTheirCountsAddUpToTheTotal() throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        Callable<VaccineReminderJob.RunResult> run = () -> {
            start.await();
            return job.run();
        };
        VaccineReminderJob.RunResult firstResult;
        VaccineReminderJob.RunResult secondResult;
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<VaccineReminderJob.RunResult> first = executor.submit(run);
            Future<VaccineReminderJob.RunResult> second = executor.submit(run);
            firstResult = first.get();
            secondResult = second.get();
        } finally {
            executor.shutdownNow();
        }

        // Each run counts only what it claimed itself: together they claimed every reminder exactly once.
        assertThat(firstResult.queued() + secondResult.queued()).isEqualTo(4);
        ArgumentCaptor<User> recipients = ArgumentCaptor.forClass(User.class);
        verify(notificationService, times(4)).notifyUser(recipients.capture(), anyString(), anyString());
        assertThat(recipients.getAllValues()).extracting(User::getId).doesNotHaveDuplicates();
        assertThat(sentCount()).isEqualTo(4);
    }

    @Test
    void theClaimFailsWhenTheDueDateMovedOutOfTheWindowSinceTheJobListedIt() {
        LocalDate today = LocalDate.now(clock);
        Vaccination v = vaccinations.get(0);
        v.setNextDueDate(today.plusDays(60));
        vaccinationRepository.save(v);

        int claimed = reminderRepository.claim(v.getId(), OffsetDateTime.now(clock), today,
                today.plusDays(VaccineReminderJob.DAYS_AHEAD));

        assertThat(claimed).isZero();
        assertThat(vaccinationRepository.findById(v.getId()).orElseThrow().getReminderSentAt()).isNull();
    }

    @Test
    void theClaimFailsWhenANewerDoseOfTheSameVaccineWasRecordedSinceTheJobListedIt() {
        LocalDate today = LocalDate.now(clock);
        Vaccination old = vaccinations.get(0);
        Vaccination newer = new Vaccination();
        newer.setPet(old.getPet());
        newer.setVaccine(vaccine);
        newer.setAdministeredAt(today);
        newer.setNextDueDate(today.plusDays(365));
        newer.setVet(old.getVet());
        vaccinations.add(vaccinationRepository.save(newer));

        int claimed = reminderRepository.claim(old.getId(), OffsetDateTime.now(clock), today,
                today.plusDays(VaccineReminderJob.DAYS_AHEAD));

        assertThat(claimed).isZero();
    }

    @Test
    void theClaimSucceedsOnceForARecordThatStillQualifies() {
        LocalDate today = LocalDate.now(clock);
        Long id = vaccinations.get(0).getId();
        LocalDate end = today.plusDays(VaccineReminderJob.DAYS_AHEAD);

        assertThat(reminderRepository.claim(id, OffsetDateTime.now(clock), today, end)).isEqualTo(1);
        assertThat(reminderRepository.claim(id, OffsetDateTime.now(clock), today, end)).isZero();
    }

    @Test
    void aSecondRunAfterTheFirstSendsNothingNew() {
        VaccineReminderJob.RunResult first = job.run();
        VaccineReminderJob.RunResult second = job.run();

        assertThat(first.queued()).isEqualTo(4);
        assertThat(second.due()).isZero();
        assertThat(second.queued()).isZero();
        verify(notificationService, times(4)).notifyUser(any(), anyString(), anyString());
    }

    @Test
    void aFailedSendReleasesTheReminderAndTheNextRunSendsItOnce() {
        doThrow(new IllegalStateException("SMTP down")).when(notificationService)
                .notifyUser(any(), anyString(), anyString());

        VaccineReminderJob.RunResult failing = job.run();   // the job itself is not affected by the failed sends

        assertThat(failing.due()).isEqualTo(4);
        assertThat(sentCount()).isZero();   // every claim was released again

        doNothing().when(notificationService).notifyUser(any(), anyString(), anyString());
        VaccineReminderJob.RunResult retry = job.run();
        job.run();

        assertThat(retry.queued()).isEqualTo(4);
        assertThat(sentCount()).isEqualTo(4);
        verify(notificationService, times(8)).notifyUser(any(), anyString(), anyString());   // 4 failed + 4 sent
    }

    private long sentCount() {
        return vaccinationRepository.findAllById(vaccinations.stream().map(Vaccination::getId).toList()).stream()
                .filter(v -> v.getReminderSentAt() != null)
                .count();
    }

    private User save(User user) {
        User saved = userRepository.save(user);
        users.add(saved);
        return saved;
    }
}
