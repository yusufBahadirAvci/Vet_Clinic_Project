package com.vetclinic.adoption.web;

import com.vetclinic.adoption.domain.ListingStatus;

/** Public detail page. Contains nothing about the owner or the applicants. */
public record PublicListingDetails(Long id, String title, String description, ListingStatus status, String petName,
                                   String species, String breed, String age, String gender, boolean neutered,
                                   String photoUrl, boolean acceptsApplications) {
}
