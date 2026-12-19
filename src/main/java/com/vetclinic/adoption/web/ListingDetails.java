package com.vetclinic.adoption.web;

import com.vetclinic.adoption.domain.ListingAction;
import com.vetclinic.adoption.domain.ListingStatus;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Listing detail in the vet panel. {@code actions} holds only the transitions valid in the current state;
 * {@code approvable} is true when the state allows approving an application (ACTIVE or RESERVED).
 */
public record ListingDetails(Long id, String title, String description, ListingStatus status, String statusLabel,
                             Long petId, String petName, String species, String photoUrl, String createdBy,
                             LocalDateTime createdAt, LocalDateTime updatedAt, boolean editable, boolean visible,
                             List<ListingAction> actions, boolean approvable, List<ApplicationItem> applications) {
}
