package com.vetclinic.adoption.web;

/** Card on the public list and the home page. */
public record ListingCard(Long id, String title, String petName, String species, String breed, String age,
                          String gender, String photoUrl, boolean reserved) {
}
