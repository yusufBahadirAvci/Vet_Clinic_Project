package com.vetclinic.adoption.event;

/**
 * Published by {@code AdoptionService} when an adoption is approved and the pet gets its new owner.
 * Delivered after commit: listeners use {@code @TransactionalEventListener(phase = AFTER_COMMIT)}.
 */
public record PetAdoptedEvent(Long listingId, Long petId, Long newOwnerId, boolean newOwnerCreated) {}
