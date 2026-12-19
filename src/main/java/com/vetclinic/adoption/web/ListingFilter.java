package com.vetclinic.adoption.web;

import com.vetclinic.pet.domain.Gender;
import com.vetclinic.pet.domain.Species;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Filters of the public list (query parameters of GET /adoptions); null = all. */
@Getter
@Setter
@NoArgsConstructor
public class ListingFilter {

    private Species species;
    private Gender gender;
    private AgeGroup age;
}
