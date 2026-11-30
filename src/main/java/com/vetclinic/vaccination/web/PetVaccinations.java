package com.vetclinic.vaccination.web;

import com.vetclinic.vaccination.VaccinationStatus;

import java.time.LocalDate;
import java.util.List;

/** Vaccination section of the vet's pet page: the timeline (newest first) and the vaccines that can be added. */
public record PetVaccinations(List<Entry> timeline, List<VaccineOption> vaccineOptions) {

    /** {@code current} is true only for the latest dose of its vaccine; older doses have status NONE. */
    public record Entry(Long id, String vaccineName, LocalDate administeredAt, LocalDate nextDueDate, String vetName,
                        String lotNumber, String notes, VaccinationStatus status, boolean current) {
    }
}
