package com.vetclinic.vaccination.web;

import java.time.LocalDate;

/** The record shown on the edit and delete confirmation pages. */
public record VaccinationDetails(Long id, Long petId, String petName, String vaccineName, LocalDate administeredAt,
                                 LocalDate nextDueDate, String vetName, String lotNumber) {
}
