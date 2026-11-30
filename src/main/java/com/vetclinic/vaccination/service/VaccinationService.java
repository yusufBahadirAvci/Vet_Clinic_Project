package com.vetclinic.vaccination.service;

import com.vetclinic.auth.CurrentUserService;
import com.vetclinic.common.exception.FieldValidationException;
import com.vetclinic.common.exception.NotFoundException;
import com.vetclinic.pet.domain.Pet;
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
import com.vetclinic.vaccination.web.VaccinationDetails;
import com.vetclinic.vaccination.web.VaccinationForm;
import com.vetclinic.vaccination.web.VaccineOption;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Vaccination records in the vet panel. All business rules for vaccinations live here. */
@Service
public class VaccinationService {

    static final String UNKNOWN_VACCINE = "Please select an existing vaccine.";
    static final String WRONG_SPECIES = "This vaccine is not suitable for the pet's species.";
    static final String ADMINISTERED_IN_FUTURE = "The date given cannot be in the future.";
    static final String ADMINISTERED_BEFORE_BIRTH = "The date given cannot be before the pet's birth date.";
    static final String DUE_BEFORE_ADMINISTERED = "The next due date cannot be before the date given.";
    static final String SINGLE_DOSE = "This is a single-dose vaccine. Leave the next due date blank.";

    private final VaccinationRepository vaccinationRepository;
    private final VaccineRepository vaccineRepository;
    private final PetRepository petRepository;
    private final CurrentUserService currentUserService;
    private final VaccinationStatusCalculator statusCalculator;
    private final Clock clock;

    public VaccinationService(VaccinationRepository vaccinationRepository, VaccineRepository vaccineRepository,
                              PetRepository petRepository, CurrentUserService currentUserService,
                              VaccinationStatusCalculator statusCalculator, Clock clock) {
        this.vaccinationRepository = vaccinationRepository;
        this.vaccineRepository = vaccineRepository;
        this.petRepository = petRepository;
        this.currentUserService = currentUserService;
        this.statusCalculator = statusCalculator;
        this.clock = clock;
    }

    /** Timeline of the pet (newest first) and the vaccines suitable for its species. */
    @Transactional(readOnly = true)
    public PetVaccinations getPetVaccinations(Long petId) {
        Pet pet = findPet(petId);
        Set<Long> latestIds = vaccinationRepository.findLatestDoseIdsByPetId(petId);
        List<PetVaccinations.Entry> timeline =
                vaccinationRepository.findAllByPetIdOrderByAdministeredAtDesc(petId).stream()
                        .sorted(Comparator.comparing(Vaccination::getAdministeredAt)
                                .thenComparing(Vaccination::getId).reversed())
                        .map(v -> toEntry(v, latestIds.contains(v.getId())))
                        .toList();
        return new PetVaccinations(timeline, optionsFor(pet).stream().map(this::toOption).toList());
    }

    /** Empty "Add vaccination" form; the date given defaults to today. */
    public VaccinationForm newForm() {
        VaccinationForm form = new VaccinationForm();
        form.setAdministeredAt(LocalDate.now(clock));
        return form;
    }

    @Transactional(readOnly = true)
    public VaccinationForm getForm(Long id) {
        Vaccination vaccination = findVaccination(id);
        VaccinationForm form = new VaccinationForm();
        form.setVaccineId(vaccination.getVaccine().getId());
        form.setAdministeredAt(vaccination.getAdministeredAt());
        form.setNextDueDate(vaccination.getNextDueDate());
        form.setLotNumber(vaccination.getLotNumber());
        form.setNotes(vaccination.getNotes());
        return form;
    }

    @Transactional(readOnly = true)
    public VaccinationDetails getDetails(Long id) {
        Vaccination v = findVaccination(id);
        return new VaccinationDetails(v.getId(), v.getPet().getId(), v.getPet().getName(), v.getVaccine().getName(),
                v.getAdministeredAt(), v.getNextDueDate(), v.getVet().getFullName(), v.getLotNumber());
    }

    /** Vaccines for the edit form. The record's own vaccine is kept even if it no longer fits the species. */
    @Transactional(readOnly = true)
    public List<VaccineOption> optionsForEdit(Long id) {
        Vaccination vaccination = findVaccination(id);
        List<Vaccine> vaccines = new ArrayList<>(optionsFor(vaccination.getPet()));
        Long ownVaccineId = vaccination.getVaccine().getId();
        if (vaccines.stream().noneMatch(v -> v.getId().equals(ownVaccineId))) {
            vaccines.add(vaccination.getVaccine());
        }
        return vaccines.stream().map(this::toOption).toList();
    }

    /** Overdue doses and doses due within 30 days, earliest (= most overdue) first. Latest doses only. */
    @Transactional(readOnly = true)
    public List<UpcomingVaccination> listUpcoming() {
        LocalDate until = LocalDate.now(clock).plusDays(VaccinationStatusCalculator.DUE_SOON_DAYS);
        return vaccinationRepository.findLatestDosesDueUntil(until).stream()
                .map(this::toUpcoming)
                .toList();
    }

    /** Adds a record to the pet, administered by the current vet; returns the new id. */
    @Transactional
    public Long create(Long petId, VaccinationForm form) {
        Vaccination vaccination = new Vaccination();
        vaccination.setPet(findPet(petId));
        apply(form, vaccination);
        vaccination.setVet(currentUserService.requireUser());
        return vaccinationRepository.save(vaccination).getId();
    }

    /** The vet who administered the dose stays the same. Returns the pet id. */
    @Transactional
    public Long update(Long id, VaccinationForm form) {
        Vaccination vaccination = findVaccination(id);
        apply(form, vaccination);
        return vaccination.getPet().getId();
    }

    /** Returns the pet id. */
    @Transactional
    public Long delete(Long id) {
        Vaccination vaccination = findVaccination(id);
        Long petId = vaccination.getPet().getId();
        vaccinationRepository.delete(vaccination);
        return petId;
    }

    /**
     * Validates and copies the form onto the entity. An existing record may keep its vaccine, and the next due date
     * that goes with it, even if the catalog changed since it was saved (docs/decisions.md, decision 14).
     */
    private void apply(VaccinationForm form, Vaccination vaccination) {
        Map<String, String> errors = new LinkedHashMap<>();
        Pet pet = vaccination.getPet();
        boolean isNew = vaccination.getId() == null;
        LocalDate administeredAt = form.getAdministeredAt();
        LocalDate nextDueDate = form.getNextDueDate();

        Vaccine vaccine = vaccineRepository.findById(form.getVaccineId()).orElse(null);
        boolean sameVaccine = !isNew && Objects.equals(vaccination.getVaccine().getId(), form.getVaccineId());
        if (vaccine == null) {
            errors.put("vaccineId", UNKNOWN_VACCINE);
        } else if (!sameVaccine && vaccine.getTargetSpecies() != null
                && vaccine.getTargetSpecies() != pet.getSpecies()) {
            errors.put("vaccineId", WRONG_SPECIES);
        }

        if (administeredAt.isAfter(LocalDate.now(clock))) {
            errors.put("administeredAt", ADMINISTERED_IN_FUTURE);
        } else if (administeredAt.isBefore(pet.getBirthDate())) {
            errors.put("administeredAt", ADMINISTERED_BEFORE_BIRTH);
        }

        if (nextDueDate != null) {
            boolean keptDate = sameVaccine && nextDueDate.equals(vaccination.getNextDueDate());
            if (nextDueDate.isBefore(administeredAt)) {
                errors.put("nextDueDate", DUE_BEFORE_ADMINISTERED);
            } else if (vaccine != null && vaccine.getRepeatIntervalDays() == null && !keptDate) {
                errors.put("nextDueDate", SINGLE_DOSE);
            }
        } else if (isNew && errors.isEmpty() && vaccine.getRepeatIntervalDays() != null) {
            nextDueDate = administeredAt.plusDays(vaccine.getRepeatIntervalDays());
        }

        if (!errors.isEmpty()) {
            throw new FieldValidationException(errors);
        }

        if (!Objects.equals(nextDueDate, vaccination.getNextDueDate())) {
            vaccination.setReminderSentAt(null);   // the owner must be reminded of the new date
        }
        vaccination.setVaccine(vaccine);
        vaccination.setAdministeredAt(administeredAt);
        vaccination.setNextDueDate(nextDueDate);
        vaccination.setLotNumber(blankToNull(form.getLotNumber()));
        vaccination.setNotes(blankToNull(form.getNotes()));
    }

    private Pet findPet(Long id) {
        return petRepository.findById(id).orElseThrow(() -> new NotFoundException("Pet not found: " + id));
    }

    private Vaccination findVaccination(Long id) {
        return vaccinationRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Vaccination not found: " + id));
    }

    private List<Vaccine> optionsFor(Pet pet) {
        return vaccineRepository.findAllByTargetSpeciesOrTargetSpeciesIsNullOrderByName(pet.getSpecies());
    }

    private VaccineOption toOption(Vaccine vaccine) {
        return new VaccineOption(vaccine.getId(), vaccine.getName(), vaccine.getRepeatIntervalDays());
    }

    private PetVaccinations.Entry toEntry(Vaccination v, boolean current) {
        VaccinationStatus status = current ? statusCalculator.statusOf(v.getNextDueDate()) : VaccinationStatus.NONE;
        return new PetVaccinations.Entry(v.getId(), v.getVaccine().getName(), v.getAdministeredAt(),
                v.getNextDueDate(), v.getVet().getFullName(), v.getLotNumber(), v.getNotes(), status, current);
    }

    private UpcomingVaccination toUpcoming(Vaccination v) {
        Pet pet = v.getPet();
        User owner = pet.getOwner();
        return new UpcomingVaccination(pet.getId(), pet.getName(),
                owner == null ? null : owner.getId(),
                owner == null ? null : owner.getFullName(),
                owner == null ? null : owner.getEmail(),
                owner == null ? null : owner.getPhone(),
                v.getVaccine().getName(), v.getNextDueDate(), statusCalculator.statusOf(v.getNextDueDate()));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
