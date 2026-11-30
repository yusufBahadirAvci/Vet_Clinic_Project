package com.vetclinic.adoption.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Create/edit form for a listing in the vet panel. */
@Getter
@Setter
@NoArgsConstructor
public class ListingForm {

    @NotBlank(message = "Please enter a title.")
    @Size(max = 100, message = "The title can be at most 100 characters.")
    private String title;

    @NotBlank(message = "Please enter a description.")
    @Size(max = 5000, message = "The description can be at most 5000 characters.")
    private String description;
}
