package com.vetclinic.adoption.repository;

import com.vetclinic.adoption.domain.AdoptionListing;
import com.vetclinic.adoption.domain.ListingStatus;
import com.vetclinic.pet.domain.Gender;
import com.vetclinic.pet.domain.Species;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.util.Collection;

/** Query building blocks for the listing pages. */
public final class AdoptionListingSpecifications {

    private AdoptionListingSpecifications() {
    }

    public static Specification<AdoptionListing> statusIn(Collection<ListingStatus> statuses) {
        return (root, query, cb) -> root.get("status").in(statuses);
    }

    public static Specification<AdoptionListing> petSpecies(Species species) {
        return (root, query, cb) -> cb.equal(root.get("pet").get("species"), species);
    }

    public static Specification<AdoptionListing> petGender(Gender gender) {
        return (root, query, cb) -> cb.equal(root.get("pet").get("gender"), gender);
    }

    public static Specification<AdoptionListing> petBornAfter(LocalDate date) {
        return (root, query, cb) -> cb.greaterThan(root.get("pet").get("birthDate"), date);
    }

    public static Specification<AdoptionListing> petBornOnOrBefore(LocalDate date) {
        return (root, query, cb) -> cb.lessThanOrEqualTo(root.get("pet").get("birthDate"), date);
    }
}
