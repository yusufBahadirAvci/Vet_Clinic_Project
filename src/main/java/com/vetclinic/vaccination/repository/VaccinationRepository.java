package com.vetclinic.vaccination.repository;

import com.vetclinic.vaccination.domain.Vaccination;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Set;

public interface VaccinationRepository extends JpaRepository<Vaccination, Long> {

    /**
     * JPQL condition on {@code v}, shared by every query that needs it: only the latest dose of each vaccine counts
     * for a pet (docs/decisions.md, decision 12). A dose followed by a newer dose of the same vaccine is ignored.
     * Same-day doses are ordered by id.
     */
    String IS_LATEST_DOSE = """
            not exists (
                select 1 from Vaccination newer
                where newer.pet = v.pet and newer.vaccine = v.vaccine
                  and (newer.administeredAt > v.administeredAt
                       or (newer.administeredAt = v.administeredAt and newer.id > v.id)))
            """;

    /** Vaccine and vet are fetched in the same query: the owner portal shows both for every record (no N+1). */
    @EntityGraph(attributePaths = {"vaccine", "vet"})
    List<Vaccination> findAllByPetIdOrderByAdministeredAtDesc(Long petId);

    /** Same as above for several pets at once, so the pet list needs one query instead of one per pet. */
    @EntityGraph(attributePaths = {"vaccine", "vet"})
    List<Vaccination> findAllByPetIdInOrderByAdministeredAtDesc(Collection<Long> petIds);

    /** Inclusive on both ends. */
    List<Vaccination> findAllByNextDueDateBetween(LocalDate from, LocalDate to);

    /** Number of pets whose latest dose of some vaccine is due between {@code from} and {@code to} (inclusive). */
    @Query("""
            select count(distinct v.pet.id) from Vaccination v
            where v.nextDueDate between :from and :to
              and\s""" + IS_LATEST_DOSE)
    long countPetsDueBetween(@Param("from") LocalDate from, @Param("to") LocalDate to);

    /** Ids of the pet's latest dose of each vaccine. */
    @Query("select v.id from Vaccination v where v.pet.id = :petId and " + IS_LATEST_DOSE)
    Set<Long> findLatestDoseIdsByPetId(@Param("petId") Long petId);

    /** Latest doses due on or before {@code until} (overdue ones included), earliest first. */
    @Query("""
            select v from Vaccination v
            join fetch v.vaccine join fetch v.pet p left join fetch p.owner
            where v.nextDueDate <= :until
              and\s""" + IS_LATEST_DOSE + " order by v.nextDueDate, p.name, v.id")
    List<Vaccination> findLatestDosesDueUntil(@Param("until") LocalDate until);
}
