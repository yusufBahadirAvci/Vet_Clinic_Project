package com.vetclinic.vaccination.web;

/** An entry of the vaccine select box. {@code repeatIntervalDays} null = single dose. */
public record VaccineOption(Long id, String name, Integer repeatIntervalDays) {
}
