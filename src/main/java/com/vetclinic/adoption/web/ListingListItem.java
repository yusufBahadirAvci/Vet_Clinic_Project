package com.vetclinic.adoption.web;

import com.vetclinic.adoption.domain.ListingStatus;

import java.time.LocalDate;

/** Row of the listing table in the vet panel. */
public record ListingListItem(Long id, String title, Long petId, String petName, String species,
                              ListingStatus status, String statusLabel, long pendingApplications,
                              LocalDate createdOn) {
}
