package com.vetclinic.vaccination.service;

import com.vetclinic.auth.CurrentUserService;
import com.vetclinic.common.exception.FieldValidationException;
import com.vetclinic.common.exception.NotFoundException;
import com.vetclinic.pet.domain.Pet;
import com.vetclinic.pet.domain.Species;
import com.vetclinic.pet.repository.PetRepository;
import com.vetclinic.user.domain.User;
import com.vetclinic.vaccination.VaccinationStatus;
import com.vetclinic.vaccination.VaccinationStatusCalculator;
import com.vetclinic.vaccination.domain.Vaccination;
import com.vetclinic.vaccination.domain.Vaccine;
import com.vetclinic.vaccination.repository.VaccinationRepository;
import com.vetclinic.vaccination.repository.VaccineRepository;
import com.vetclinic.vaccination.web.PetVaccinations;
import com.vetclinic.vaccination.web.UpcomingVaccination;
import com.vetclinic.vaccination.web.VaccinationForm;
import com.vetclinic.vaccination.web.VaccineOption;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.vetclinic.support.TestData.owner;
import static com.vetclinic.support.TestData.pet;
import static com.vetclinic.support.TestData.vaccine;
import static com.vetclinic.support.TestData.vet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.MAP;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)   // shared fixture in setUp
class VaccinationServiceTest {

    /** 2026-10-31 00:30 in Istanbul (still 2026-10-30 in UTC). */
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-10-30T21:30:00Z"), ZoneId.of("Europe/Istanbul"));
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 31);
    private static final Long PET_ID = 1L;
    private static final Long RABIES = 10L;
    private static final Long DOG_COMBO = 11L;
    private static final Long CAT_COMBO = 12L;
    private static final Long SINGLE = 13L;
    private static final Long RECORD = 20L;

    @Mock
    private VaccinationRepository vaccinationRepository;
    @Mock
    private VaccineRepository vaccineRepository;
    @Mock
    private PetRepository petRepository;
    @Mock
    private CurrentUserService currentUserService;

    private VaccinationService service;
    private Pet max;
    private User vet;
    private Vaccine rabies;
    private Vaccine catCombo;

    @BeforeEach
    void setUp() {
        service = new VaccinationService(vaccinationRepository, vaccineRepository, petRepository, currentUserService,
                new VaccinationStatusCalculator(CLOCK), CLOCK);
        max = pet("Max", Species.DOG, owner("Ayşe Demir", "ayse@example.com"));
        max.setId(PET_ID);
        vet = vet("Dr. Vet", "vet@example.com");
        rabies = catalog(RABIES, "Rabies", null, 365);
        catalog(DOG_COMBO, "Dog Combo", Species.DOG, 30);
        catCombo = catalog(CAT_COMBO, "Cat Combo", Species.CAT, 365);
        catalog(SINGLE, "One Shot", null, null);
        when(petRepository.findById(PET_ID)).thenReturn(Optional.of(max));
        when(currentUserService.requireUser()).thenReturn(vet);
        when(vaccinationRepository.save(any(Vaccination.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void nextDoseIsCalculatedFromTheRepeatInterval() {
        assertThat(create(form(RABIES, TODAY, null)).getNextDueDate()).isEqualTo(LocalDate.of(2027, 10, 31));
    }

    @Test
    void savesTrimmedTextAndTheCurrentVet() {
        VaccinationForm form = form(DOG_COMBO, TODAY, null);
        form.setLotNumber("  LOT-1 ");
        form.setNotes("   ");

        Vaccination saved = create(form);

        assertThat(saved.getPet()).isSameAs(max);
        assertThat(saved.getVet()).isSameAs(vet);
        assertThat(saved.getLotNumber()).isEqualTo("LOT-1");
        assertThat(saved.getNotes()).isNull();
        assertThat(saved.getNextDueDate()).isEqualTo(TODAY.plusDays(30));
    }

    @Test
    void enteredNextDueDateIsKept() {
        assertThat(create(form(RABIES, TODAY, TODAY.plusDays(21))).getNextDueDate()).isEqualTo(TODAY.plusDays(21));
    }

    @Test
    void singleDoseVaccineHasNoNextDose() {
        assertThat(create(form(SINGLE, TODAY, null)).getNextDueDate()).isNull();
    }

    @Test
    void nextDueDateForSingleDoseVaccineIsRejected() {
        assertCreateFails(form(SINGLE, TODAY, TODAY.plusDays(30)), "nextDueDate", VaccinationService.SINGLE_DOSE);
    }

    @Test
    void futureDateIsRejected() {
        assertCreateFails(form(RABIES, TODAY.plusDays(1), null), "administeredAt",
                VaccinationService.ADMINISTERED_IN_FUTURE);
    }

    @Test
    void dateBeforeBirthIsRejectedButBirthDateItselfIsAllowed() {
        assertCreateFails(form(RABIES, max.getBirthDate().minusDays(1), null), "administeredAt",
                VaccinationService.ADMINISTERED_BEFORE_BIRTH);
        assertThat(create(form(RABIES, max.getBirthDate(), null)).getAdministeredAt()).isEqualTo(max.getBirthDate());
    }

    @Test
    void nextDueBeforeAdministeredIsRejectedButSameDayIsAllowed() {
        assertCreateFails(form(RABIES, TODAY, TODAY.minusDays(1)), "nextDueDate",
                VaccinationService.DUE_BEFORE_ADMINISTERED);
        assertThat(create(form(RABIES, TODAY, TODAY)).getNextDueDate()).isEqualTo(TODAY);
    }

    @Test
    void wrongSpeciesIsRejected() {
        assertCreateFails(form(CAT_COMBO, TODAY, null), "vaccineId", VaccinationService.WRONG_SPECIES);
    }

    @Test
    void unknownVaccineIsAFieldError() {
        assertCreateFails(form(99L, TODAY, null), "vaccineId", VaccinationService.UNKNOWN_VACCINE);
    }

    @Test
    void allErrorsAreReportedTogether() {
        assertThatThrownBy(() -> service.create(PET_ID, form(CAT_COMBO, TODAY.plusDays(2), TODAY)))
                .isInstanceOf(FieldValidationException.class)
                .extracting(e -> ((FieldValidationException) e).getFieldErrors(), MAP)
                .containsOnlyKeys("vaccineId", "administeredAt", "nextDueDate");
    }

    @Test
    void newFormDefaultsToTodayInIstanbul() {
        assertThat(service.newForm().getAdministeredAt()).isEqualTo(TODAY);
    }

    @Test
    void editKeepsTheVetAndABlankNextDueDate() {
        User otherVet = vet("Dr. Other", "other@example.com");
        Vaccination record = record(rabies, TODAY.minusDays(10), TODAY.plusDays(355));
        record.setVet(otherVet);

        assertThat(service.update(RECORD, form(RABIES, TODAY.minusDays(5), null))).isEqualTo(PET_ID);

        assertThat(record.getAdministeredAt()).isEqualTo(TODAY.minusDays(5));
        assertThat(record.getNextDueDate()).isNull();
        assertThat(record.getVet()).isSameAs(otherVet);
        verify(currentUserService, never()).requireUser();
    }

    @Test
    void changingTheNextDueDateClearsTheReminderOtherEditsKeepIt() {
        LocalDate due = TODAY.plusDays(3);
        Vaccination record = record(rabies, TODAY.minusDays(10), due);
        OffsetDateTime sent = OffsetDateTime.now(CLOCK);
        record.setReminderSentAt(sent);

        service.update(RECORD, form(RABIES, TODAY.minusDays(9), due));
        assertThat(record.getReminderSentAt()).isEqualTo(sent);

        service.update(RECORD, form(RABIES, TODAY.minusDays(9), due.plusDays(1)));
        assertThat(record.getReminderSentAt()).isNull();
    }

    @Test
    void editMayKeepAVaccineThatNoLongerFitsButCannotSwitchToOne() {
        Vaccination kept = record(catCombo, TODAY.minusDays(10), null);
        VaccinationForm form = form(CAT_COMBO, TODAY.minusDays(10), null);
        form.setNotes("typo fixed");
        service.update(RECORD, form);
        assertThat(kept.getNotes()).isEqualTo("typo fixed");

        record(rabies, TODAY.minusDays(10), null);
        assertFails(() -> service.update(RECORD, form(CAT_COMBO, TODAY, null)), "vaccineId",
                VaccinationService.WRONG_SPECIES);
    }

    @Test
    void editMayKeepTheDateOfAVaccineThatBecameSingleDoseButNotChangeIt() {
        LocalDate due = TODAY.plusDays(100);
        Vaccination record = record(rabies, TODAY.minusDays(10), due);
        rabies.setRepeatIntervalDays(null);

        service.update(RECORD, form(RABIES, TODAY.minusDays(10), due));
        assertThat(record.getNextDueDate()).isEqualTo(due);

        assertFails(() -> service.update(RECORD, form(RABIES, TODAY.minusDays(10), due.plusDays(1))), "nextDueDate",
                VaccinationService.SINGLE_DOSE);
        assertThat(record.getNextDueDate()).isEqualTo(due);
    }

    @Test
    void editOptionsIncludeTheRecordsOwnVaccine() {
        record(catCombo, TODAY, null);
        when(vaccineRepository.findAllByTargetSpeciesOrTargetSpeciesIsNullOrderByName(Species.DOG))
                .thenReturn(List.of(rabies));

        assertThat(service.optionsForEdit(RECORD)).extracting(VaccineOption::id).containsExactly(RABIES, CAT_COMBO);
    }

    @Test
    void deleteRemovesTheRecordAndReturnsThePet() {
        Vaccination record = record(rabies, TODAY, null);

        assertThat(service.delete(RECORD)).isEqualTo(PET_ID);
        verify(vaccinationRepository).delete(record);
    }

    @Test
    void missingPetOrRecordIsNotFound() {
        VaccinationForm form = form(RABIES, TODAY, null);

        assertThatThrownBy(() -> service.create(99L, form)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.getPetVaccinations(99L)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.getForm(99L)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.getDetails(99L)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.update(99L, form)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.delete(99L)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void timelineIsNewestFirstAndOnlyTheLatestDoseHasAStatus() {
        Vaccination older = record(rabies, TODAY.minusDays(400), TODAY.minusDays(35));
        older.setId(21L);
        Vaccination sameDayLowerId = record(rabies, TODAY.minusDays(10), TODAY.plusDays(5));
        sameDayLowerId.setId(22L);
        Vaccination latest = record(rabies, TODAY.minusDays(10), TODAY.plusDays(355));
        latest.setId(23L);
        when(vaccinationRepository.findAllByPetIdOrderByAdministeredAtDesc(PET_ID))
                .thenReturn(List.of(sameDayLowerId, latest, older));
        when(vaccinationRepository.findLatestDoseIdsByPetId(PET_ID)).thenReturn(Set.of(23L));

        List<PetVaccinations.Entry> timeline = service.getPetVaccinations(PET_ID).timeline();

        assertThat(timeline).extracting(PetVaccinations.Entry::id).containsExactly(23L, 22L, 21L);
        assertThat(timeline).extracting(PetVaccinations.Entry::status)
                .containsExactly(VaccinationStatus.OK, VaccinationStatus.NONE, VaccinationStatus.NONE);
    }

    @Test
    void upcomingAsksForThirtyDaysAndHandlesPetsWithoutOwner() {
        Vaccination overdue = record(rabies, TODAY.minusDays(370), TODAY.minusDays(5));
        Vaccination noOwner = record(rabies, TODAY.minusDays(335), TODAY.plusDays(30));
        Pet buddy = pet("Buddy", Species.DOG, null);
        buddy.setId(2L);
        noOwner.setPet(buddy);
        when(vaccinationRepository.findLatestDosesDueUntil(TODAY.plusDays(30))).thenReturn(List.of(overdue, noOwner));

        List<UpcomingVaccination> upcoming = service.listUpcoming();

        assertThat(upcoming).extracting(UpcomingVaccination::status)
                .containsExactly(VaccinationStatus.OVERDUE, VaccinationStatus.DUE_SOON);
        assertThat(upcoming.get(0).ownerEmail()).isEqualTo("ayse@example.com");
        assertThat(upcoming.get(0).toString()).doesNotContain("ayse@example.com");
        assertThat(upcoming.get(1).ownerName()).isNull();
    }

    private Vaccination create(VaccinationForm form) {
        service.create(PET_ID, form);
        ArgumentCaptor<Vaccination> saved = ArgumentCaptor.forClass(Vaccination.class);
        verify(vaccinationRepository).save(saved.capture());
        return saved.getValue();
    }

    private void assertCreateFails(VaccinationForm form, String field, String message) {
        assertFails(() -> service.create(PET_ID, form), field, message);
        verify(vaccinationRepository, never()).save(any());
    }

    private static void assertFails(ThrowingCallable call, String field, String message) {
        assertThatThrownBy(call)
                .isInstanceOf(FieldValidationException.class)
                .extracting(e -> ((FieldValidationException) e).getFieldErrors(), MAP)
                .containsEntry(field, message);
    }

    private Vaccine catalog(Long id, String name, Species species, Integer interval) {
        Vaccine vaccine = vaccine(name, species);
        vaccine.setId(id);
        vaccine.setRepeatIntervalDays(interval);
        when(vaccineRepository.findById(id)).thenReturn(Optional.of(vaccine));
        return vaccine;
    }

    private Vaccination record(Vaccine vaccine, LocalDate administeredAt, LocalDate nextDueDate) {
        Vaccination v = new Vaccination();
        v.setId(RECORD);
        v.setPet(max);
        v.setVaccine(vaccine);
        v.setVet(vet);
        v.setAdministeredAt(administeredAt);
        v.setNextDueDate(nextDueDate);
        when(vaccinationRepository.findById(RECORD)).thenReturn(Optional.of(v));
        return v;
    }

    private static VaccinationForm form(Long vaccineId, LocalDate administeredAt, LocalDate nextDueDate) {
        VaccinationForm form = new VaccinationForm();
        form.setVaccineId(vaccineId);
        form.setAdministeredAt(administeredAt);
        form.setNextDueDate(nextDueDate);
        return form;
    }
}
