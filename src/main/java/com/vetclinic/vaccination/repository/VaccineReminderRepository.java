package com.vetclinic.vaccination.repository;

import com.vetclinic.vaccination.domain.Vaccination;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/** Queries of the reminder job and listener. The latest-dose rule is {@link VaccinationRepository#IS_LATEST_DOSE}. */
public interface VaccineReminderRepository extends Repository<Vaccination, Long> {

    /**
     * Ids of the doses to remind about: due between {@code from} and {@code to} (inclusive), not reminded yet,
     * the latest dose of its vaccine for the pet, and the pet has an active owner.
     */
    @Query("""
            select v.id from Vaccination v
            join v.pet p join p.owner o
            where v.nextDueDate between :from and :to
              and v.reminderSentAt is null
              and o.active = true
              and\s""" + VaccinationRepository.IS_LATEST_DOSE + " order by v.id")
    List<Long> findIdsToRemind(@Param("from") LocalDate from, @Param("to") LocalDate to);

    /** The record with everything the message needs (pet, owner, vaccine); empty if the pet has no owner. */
    @Query("""
            select v from Vaccination v
            join fetch v.vaccine join fetch v.pet p join fetch p.owner
            where v.id = :id""")
    Optional<Vaccination> findForReminder(@Param("id") Long id);

    /**
     * Marks the reminder as sent, but only if nobody did it before AND the record still qualifies: its due date is
     * still between {@code from} and {@code to} and it is still the latest dose of its vaccine (a vet may have
     * changed it since the job listed the ids). One atomic update, so when two runs handle the same record at the
     * same time exactly one of them gets 1 back and sends the message; 0 means "do not send".
     */
    @Transactional
    @Modifying
    @Query("""
            update Vaccination v set v.reminderSentAt = :sentAt
            where v.id = :id and v.reminderSentAt is null
              and v.nextDueDate between :from and :to
              and\s""" + VaccinationRepository.IS_LATEST_DOSE)
    int claim(@Param("id") Long id, @Param("sentAt") OffsetDateTime sentAt,
              @Param("from") LocalDate from, @Param("to") LocalDate to);

    /** Undoes {@link #claim} after a failed send, so the next run tries again. */
    @Transactional
    @Modifying
    @Query("update Vaccination v set v.reminderSentAt = null where v.id = :id")
    int release(@Param("id") Long id);
}
