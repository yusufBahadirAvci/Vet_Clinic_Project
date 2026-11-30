package com.vetclinic.adoption.event;

/**
 * Published by {@code AdoptionService} when an adoption application is rejected.
 * Delivered after commit: listeners use {@code @TransactionalEventListener(phase = AFTER_COMMIT)}.
 */
public record ApplicationRejectedEvent(Long applicationId) {}
