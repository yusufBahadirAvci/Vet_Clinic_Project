package com.vetclinic.vaccination.web;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

/** Add/edit form for a vaccination. Format checks only; all rules are in {@code VaccinationService}. */
@Getter
@Setter
@NoArgsConstructor
public class VaccinationForm {

    @NotNull(message = "Please select the vaccine.")
    private Long vaccineId;

    @NotNull(message = "Please enter the date the vaccine was given.")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate administeredAt;

    /** Blank: calculated when adding, "no further dose" when editing (docs/decisions.md, decision 14). */
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate nextDueDate;

    @Size(max = 40, message = "The lot number can be at most 40 characters.")
    private String lotNumber;

    @Size(max = 500, message = "The notes can be at most 500 characters.")
    private String notes;
}
