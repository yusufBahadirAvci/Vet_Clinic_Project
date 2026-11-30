package com.vetclinic.vaccination.event;

/**
 * Published by {@code VaccineReminderJob} for every vaccination whose owner should be reminded.
 * Handled by {@code VaccineReminderListener}, which sends the message and marks the record as reminded.
 */
public record VaccineDueEvent(Long vaccinationId) {}
