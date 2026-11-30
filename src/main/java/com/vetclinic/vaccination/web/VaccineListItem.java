package com.vetclinic.vaccination.web;

/** A row of the vaccine catalog. {@code repeatIntervalDays} null = single dose. */
public record VaccineListItem(Long id, String name, String species, Integer repeatIntervalDays, String description) {
}
