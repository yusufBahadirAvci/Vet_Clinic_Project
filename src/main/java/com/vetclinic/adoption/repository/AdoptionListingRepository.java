package com.vetclinic.adoption.repository;

import com.vetclinic.adoption.domain.AdoptionListing;
import com.vetclinic.adoption.domain.ListingStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AdoptionListingRepository
        extends JpaRepository<AdoptionListing, Long>, JpaSpecificationExecutor<AdoptionListing> {

    List<AdoptionListing> findAllByStatusIn(Collection<ListingStatus> statuses);

    Optional<AdoptionListing> findByPetId(Long petId);

    /** The pet is fetched in the same query (no N+1). */
    @Override
    @EntityGraph(attributePaths = "pet")
    List<AdoptionListing> findAll(Specification<AdoptionListing> spec, Sort sort);

    @EntityGraph(attributePaths = "pet")
    List<AdoptionListing> findTop3ByStatusOrderByCreatedAtDescIdDesc(ListingStatus status);

    /**
     * Locks the listing row until the transaction ends, so status changes, edits and applications of one listing
     * run one after another. The pet is not joined: it is read after the lock and therefore up to date.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from AdoptionListing l where l.id = :id")
    Optional<AdoptionListing> findByIdForUpdate(@Param("id") Long id);
}
