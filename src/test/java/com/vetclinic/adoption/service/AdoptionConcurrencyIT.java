package com.vetclinic.adoption.service;

import com.vetclinic.AbstractIntegrationTest;
import com.vetclinic.adoption.domain.AdoptionListing;
import com.vetclinic.adoption.domain.ListingStatus;
import com.vetclinic.adoption.repository.AdoptionListingRepository;
import com.vetclinic.adoption.web.ApplicationForm;
import com.vetclinic.common.exception.FieldValidationException;
import com.vetclinic.pet.domain.Pet;
import com.vetclinic.pet.domain.Species;
import com.vetclinic.pet.repository.PetRepository;
import com.vetclinic.support.TestData;
import com.vetclinic.user.domain.User;
import com.vetclinic.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/** Not transactional: every submit needs its own committed transaction. Cleans up after itself. */
class AdoptionConcurrencyIT extends AbstractIntegrationTest {

    private static final int SUBMITS = 8;

    @Autowired
    private AdoptionService adoptionService;
    @Autowired
    private AdoptionListingRepository listingRepository;
    @Autowired
    private PetRepository petRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private User vet;
    private Pet pet;
    private AdoptionListing listing;

    @AfterEach
    void cleanUp() {
        if (listing != null) {
            jdbcTemplate.update("DELETE FROM adoption_applications WHERE listing_id = ?", listing.getId());
            jdbcTemplate.update("DELETE FROM adoption_listings WHERE id = ?", listing.getId());
        }
        if (pet != null) {
            jdbcTemplate.update("DELETE FROM pets WHERE id = ?", pet.getId());
        }
        if (vet != null) {
            jdbcTemplate.update("DELETE FROM users WHERE id = ?", vet.getId());
        }
    }

    @Test
    void parallelSubmitsOfTheSameContactCreateOneApplication() throws Exception {
        vet = userRepository.save(TestData.vet("Dr. Vet", "vet@y5-concurrency.test"));
        pet = petRepository.save(TestData.pet("Buddy", Species.DOG, null));
        listing = listingRepository.save(TestData.listing(pet, vet, ListingStatus.ACTIVE));
        Long listingId = listing.getId();
        CountDownLatch start = new CountDownLatch(1);
        int saved = 0;

        try (ExecutorService executor = Executors.newFixedThreadPool(SUBMITS)) {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < SUBMITS; i++) {
                results.add(executor.submit(() -> {
                    start.await();
                    try {
                        adoptionService.apply(listingId, form());
                        return true;
                    } catch (FieldValidationException e) {
                        return false;
                    }
                }));
            }
            start.countDown();
            for (Future<Boolean> result : results) {
                saved += result.get() ? 1 : 0;
            }
        }

        assertThat(saved).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM adoption_applications WHERE listing_id = ?",
                Long.class, listingId)).isEqualTo(1L);
    }

    private static ApplicationForm form() {
        ApplicationForm form = new ApplicationForm();
        form.setFullName("Kerem");
        form.setEmail("kerem@y5-concurrency.test");
        form.setKvkkConsent(true);
        return form;
    }
}
