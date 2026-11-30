package com.vetclinic.vaccination.web;

import com.vetclinic.vaccination.VaccinationStatus;

import java.time.LocalDate;

/** A row of the upcoming list. The owner fields are null when the pet has no owner. */
public record UpcomingVaccination(Long petId, String petName, Long ownerId, String ownerName, String ownerEmail,
                                  String ownerPhone, String vaccineName, LocalDate dueDate,
                                  VaccinationStatus status) {

    /** Contact data must never reach a log, so it is left out here. */
    @Override
    public String toString() {
        return "UpcomingVaccination[petId=" + petId + ", dueDate=" + dueDate + "]";
    }
}
