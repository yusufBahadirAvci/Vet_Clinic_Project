package com.vetclinic.adoption.repository;

import com.vetclinic.adoption.domain.AdoptionApplication;
import com.vetclinic.adoption.domain.ApplicationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface AdoptionApplicationRepository extends JpaRepository<AdoptionApplication, Long> {

    Optional<AdoptionApplication> findByIdAndListingId(Long id, Long listingId);

    List<AdoptionApplication> findAllByListingIdOrderByCreatedAt(Long listingId);

    List<AdoptionApplication> findAllByListingIdAndStatus(Long listingId, ApplicationStatus status);

    long countByStatus(ApplicationStatus status);

    /** Number of applications with this status per listing; listings without any are missing. */
    @Query("select a.listing.id as listingId, count(a) as total from AdoptionApplication a "
            + "where a.status = :status group by a.listing.id")
    List<ListingCount> countPerListing(@Param("status") ApplicationStatus status);

    boolean existsByListingIdAndStatusAndApplicantEmail(Long listingId, ApplicationStatus status, String email);

    boolean existsByListingIdAndStatusAndApplicantPhone(Long listingId, ApplicationStatus status, String phone);

    interface ListingCount {

        Long getListingId();

        long getTotal();
    }
}
