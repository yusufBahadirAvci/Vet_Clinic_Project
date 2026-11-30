package com.vetclinic.vaccination.service;

import com.vetclinic.common.exception.FieldValidationException;
import com.vetclinic.common.exception.NotFoundException;
import com.vetclinic.common.web.EnumLabels;
import com.vetclinic.vaccination.domain.Vaccine;
import com.vetclinic.vaccination.repository.VaccineRepository;
import com.vetclinic.vaccination.web.VaccineForm;
import com.vetclinic.vaccination.web.VaccineListItem;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** The clinic's vaccine catalog. */
@Service
public class VaccineService {

    static final String NAME_TAKEN = "A vaccine with this name already exists.";

    private final VaccineRepository vaccineRepository;

    public VaccineService(VaccineRepository vaccineRepository) {
        this.vaccineRepository = vaccineRepository;
    }

    @Transactional(readOnly = true)
    public List<VaccineListItem> list() {
        return vaccineRepository.findAllByOrderByName().stream()
                .map(v -> new VaccineListItem(v.getId(), v.getName(),
                        v.getTargetSpecies() == null ? "All" : EnumLabels.of(v.getTargetSpecies()),
                        v.getRepeatIntervalDays(), v.getDescription()))
                .toList();
    }

    @Transactional(readOnly = true)
    public VaccineForm getForm(Long id) {
        Vaccine vaccine = findVaccine(id);
        VaccineForm form = new VaccineForm();
        form.setName(vaccine.getName());
        form.setTargetSpecies(vaccine.getTargetSpecies());
        form.setRepeatIntervalDays(vaccine.getRepeatIntervalDays());
        form.setDescription(vaccine.getDescription());
        return form;
    }

    /** Creates a vaccine; returns the new id. */
    @Transactional
    public Long create(VaccineForm form) {
        Vaccine vaccine = new Vaccine();
        apply(form, vaccine, null);
        return vaccineRepository.save(vaccine).getId();
    }

    /** Existing vaccination records keep the next due dates they were saved with. */
    @Transactional
    public void update(Long id, VaccineForm form) {
        apply(form, findVaccine(id), id);
    }

    private Vaccine findVaccine(Long id) {
        return vaccineRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Vaccine not found: " + id));
    }

    /** {@code ownId} is the vaccine being edited (null when creating), so its own name is not a duplicate. */
    private void apply(VaccineForm form, Vaccine vaccine, Long ownId) {
        String name = form.getName().trim();
        boolean taken = ownId == null ? vaccineRepository.existsByNameIgnoreCase(name)
                : vaccineRepository.existsByNameIgnoreCaseAndIdNot(name, ownId);
        if (taken) {
            throw new FieldValidationException("name", NAME_TAKEN);
        }
        vaccine.setName(name);
        vaccine.setTargetSpecies(form.getTargetSpecies());
        vaccine.setRepeatIntervalDays(form.getRepeatIntervalDays());
        String description = form.getDescription();
        vaccine.setDescription(description == null || description.isBlank() ? null : description.trim());
    }
}
