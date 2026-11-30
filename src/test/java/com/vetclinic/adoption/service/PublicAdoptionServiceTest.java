package com.vetclinic.adoption.service;

import com.vetclinic.adoption.domain.AdoptionListing;
import com.vetclinic.adoption.domain.ListingStatus;
import com.vetclinic.adoption.repository.AdoptionListingRepository;
import com.vetclinic.adoption.web.AgeGroup;
import com.vetclinic.adoption.web.PublicListingDetails;
import com.vetclinic.common.AgeFormatter;
import com.vetclinic.common.exception.NotFoundException;
import com.vetclinic.pet.domain.Species;
import com.vetclinic.support.TestData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PublicAdoptionServiceTest {

    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-11-30T09:00:00Z"), ZoneId.of("Europe/Istanbul"));

    @Mock
    private AdoptionListingRepository listingRepository;

    private PublicAdoptionService service;

    @BeforeEach
    void setUp() {
        service = new PublicAdoptionService(listingRepository, new AgeFormatter(CLOCK), CLOCK);
    }

    @ParameterizedTest
    @EnumSource(value = ListingStatus.class, names = {"DRAFT", "CLOSED"})
    void draftAndClosedListingsAreNotFound(ListingStatus status) {
        when(listingRepository.findById(7L)).thenReturn(Optional.of(listing(status)));

        assertThatThrownBy(() -> service.getDetails(7L)).isInstanceOf(NotFoundException.class);
    }

    @ParameterizedTest
    @CsvSource({"ACTIVE, true", "RESERVED, false", "ADOPTED, false"})
    void publicListingsAreShownAndOnlyActiveAcceptsApplications(ListingStatus status, boolean accepts) {
        when(listingRepository.findById(7L)).thenReturn(Optional.of(listing(status)));

        PublicListingDetails details = service.getDetails(7L);

        assertThat(details.petName()).isEqualTo("Buddy");
        assertThat(details.acceptsApplications()).isEqualTo(accepts);
    }

    @Test
    void unknownListingIsNotFound() {
        assertThatThrownBy(() -> service.getDetails(99L)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void latestAreTheNewestActiveListingsAsCards() {
        when(listingRepository.findTop3ByStatusOrderByCreatedAtDescIdDesc(ListingStatus.ACTIVE))
                .thenReturn(List.of(listing(ListingStatus.ACTIVE)));

        assertThat(service.latest()).singleElement().satisfies(card -> {
            assertThat(card.species()).isEqualTo("Dog");
            assertThat(card.age()).isEqualTo("4 years");
            assertThat(card.reserved()).isFalse();
        });
    }

    /** Every birth date belongs to exactly one group; a birthday moves the pet to the next one. */
    @ParameterizedTest
    @CsvSource({
            "2026-11-30, 2026-11-30, BABY",
            "2026-11-30, 2025-12-01, BABY",
            "2026-11-30, 2025-11-30, YOUNG",
            "2026-11-30, 2023-12-01, YOUNG",
            "2026-11-30, 2023-11-30, ADULT",
            "2026-11-30, 2018-12-01, ADULT",
            "2026-11-30, 2018-11-30, SENIOR",
            "2026-11-30, 2005-01-01, SENIOR",
            "2025-02-28, 2024-02-29, BABY",
            "2025-03-01, 2024-02-29, YOUNG"})
    void ageGroupBoundaries(LocalDate today, LocalDate birthDate, AgeGroup expected) {
        assertThat(Arrays.stream(AgeGroup.values()).filter(g -> !birthDate.isAfter(g.bornOnOrBefore(today))
                && (g.bornAfter(today) == null || birthDate.isAfter(g.bornAfter(today)))))
                .containsExactly(expected);
    }

    private static AdoptionListing listing(ListingStatus status) {
        AdoptionListing listing = TestData.listing(TestData.pet("Buddy", Species.DOG, null),
                TestData.vet("Dr. Vet", "vet@example.com"), status);
        listing.setId(7L);
        return listing;
    }
}
