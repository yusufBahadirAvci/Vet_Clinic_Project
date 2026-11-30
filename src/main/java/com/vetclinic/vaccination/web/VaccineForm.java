package com.vetclinic.vaccination.web;

import com.vetclinic.pet.domain.Species;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Create/edit form for a catalog vaccine. Name uniqueness is checked in {@code VaccineService}. */
@Getter
@Setter
@NoArgsConstructor
public class VaccineForm {

    @NotBlank(message = "Please enter the vaccine name.")
    @Size(max = 80, message = "The name can be at most 80 characters.")
    private String name;

    /** null = all species. */
    private Species targetSpecies;

    /** null = single dose. */
    @Min(value = 1, message = "The repeat interval must be at least 1 day.")
    @Max(value = 3650, message = "The repeat interval can be at most 3650 days.")
    private Integer repeatIntervalDays;

    @Size(max = 500, message = "The description can be at most 500 characters.")
    private String description;
}
