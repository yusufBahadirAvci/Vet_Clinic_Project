package com.vetclinic.adoption.service;

/** Outcome of an approved application: the vet is sent to the new owner's page. */
public record ApprovalResult(String petName, Long ownerId, String ownerName, boolean ownerCreated) {
}
