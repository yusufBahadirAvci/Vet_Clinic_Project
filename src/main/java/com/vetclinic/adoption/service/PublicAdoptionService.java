package com.vetclinic.adoption.service;

import com.vetclinic.adoption.domain.AdoptionListing;
import com.vetclinic.adoption.domain.ListingStatus;
import com.vetclinic.adoption.repository.AdoptionListingRepository;
import com.vetclinic.adoption.repository.AdoptionListingSpecifications;
import com.vetclinic.adoption.web.ListingCard;
import com.vetclinic.adoption.web.ListingFilter;
import com.vetclinic.adoption.web.PublicListingDetails;
import com.vetclinic.common.AgeFormatter;
import com.vetclinic.common.exception.NotFoundException;
import com.vetclinic.common.web.EnumLabels;
import com.vetclinic.pet.domain.Pet;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** What visitors can see of the adoption listings. */
@Service
public class PublicAdoptionService {

    /** Shown on the list page. */
    private static final Set<ListingStatus> LISTED = Set.of(ListingStatus.ACTIVE, ListingStatus.RESERVED);

    /** Have a public detail page. */
    static final Set<ListingStatus> VISIBLE =
            Set.of(ListingStatus.ACTIVE, ListingStatus.RESERVED, ListingStatus.ADOPTED);

    private final AdoptionListingRepository listingRepository;
    private final AgeFormatter ageFormatter;
    private final Clock clock;

    public PublicAdoptionService(AdoptionListingRepository listingRepository, AgeFormatter ageFormatter,
                                 Clock clock) {
        this.listingRepository = listingRepository;
        this.ageFormatter = ageFormatter;
        this.clock = clock;
    }

    /** ACTIVE and RESERVED listings matching the filter, newest first. */
    @Transactional(readOnly = true)
    public List<ListingCard> search(ListingFilter filter) {
        Specification<AdoptionListing> spec = AdoptionListingSpecifications.statusIn(LISTED);
        if (filter.getSpecies() != null) {
            spec = spec.and(AdoptionListingSpecifications.petSpecies(filter.getSpecies()));
        }
        if (filter.getGender() != null) {
            spec = spec.and(AdoptionListingSpecifications.petGender(filter.getGender()));
        }
        if (filter.getAge() != null) {
            LocalDate today = LocalDate.now(clock);
            spec = spec.and(AdoptionListingSpecifications.petBornOnOrBefore(filter.getAge().bornOnOrBefore(today)));
            LocalDate bornAfter = filter.getAge().bornAfter(today);
            if (bornAfter != null) {
                spec = spec.and(AdoptionListingSpecifications.petBornAfter(bornAfter));
            }
        }
        return listingRepository.findAll(spec, Sort.by(Sort.Direction.DESC, "createdAt", "id")).stream()
                .map(this::toCard).toList();
    }

    /** The three newest ACTIVE listings (home page). */
    @Transactional(readOnly = true)
    public List<ListingCard> latest() {
        return listingRepository.findTop3ByStatusOrderByCreatedAtDescIdDesc(ListingStatus.ACTIVE).stream()
                .map(this::toCard).toList();
    }

    /** DRAFT and CLOSED listings do not exist for visitors. */
    @Transactional(readOnly = true)
    public PublicListingDetails getDetails(Long id) {
        AdoptionListing listing = listingRepository.findById(id)
                .filter(l -> VISIBLE.contains(l.getStatus()))
                .orElseThrow(() -> new NotFoundException("Listing not found: " + id));
        Pet pet = listing.getPet();
        return new PublicListingDetails(listing.getId(), listing.getTitle(), listing.getDescription(),
                listing.getStatus(), pet.getName(), EnumLabels.of(pet.getSpecies()), pet.getBreed(),
                ageFormatter.format(pet.getBirthDate()), EnumLabels.of(pet.getGender()), pet.isNeutered(),
                pet.getPhotoUrl(), listing.state().acceptsApplications());
    }

    private ListingCard toCard(AdoptionListing listing) {
        Pet pet = listing.getPet();
        return new ListingCard(listing.getId(), listing.getTitle(), pet.getName(), EnumLabels.of(pet.getSpecies()),
                pet.getBreed(), ageFormatter.format(pet.getBirthDate()), EnumLabels.of(pet.getGender()),
                pet.getPhotoUrl(), listing.getStatus() == ListingStatus.RESERVED);
    }
}
