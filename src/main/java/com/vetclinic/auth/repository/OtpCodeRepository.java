package com.vetclinic.auth.repository;

import com.vetclinic.auth.domain.OtpCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

public interface OtpCodeRepository extends JpaRepository<OtpCode, Long> {

    List<OtpCode> findAllByUserIdAndUsedAtIsNull(Long userId);

    Optional<OtpCode> findTopByDestinationOrderByCreatedAtDesc(String destination);

    /**
     * Takes one verify attempt in a single conditional UPDATE, so parallel requests cannot all read the same
     * old count. The row stays locked until the transaction ends, which also queues concurrent attempts.
     *
     * @return 1 if an attempt was taken, 0 if the code has already used up its {@code maxAttempts}
     */
    @Modifying
    @Query("update OtpCode o set o.attemptCount = o.attemptCount + 1 "
            + "where o.id = :id and o.attemptCount < :maxAttempts")
    int takeAttempt(@Param("id") Long id, @Param("maxAttempts") int maxAttempts);

    /**
     * Marks the code as used, but only if nobody did it first.
     *
     * @return 1 if this call used the code, 0 if it was already used
     */
    @Modifying
    @Query("update OtpCode o set o.usedAt = :usedAt where o.id = :id and o.usedAt is null")
    int markUsed(@Param("id") Long id, @Param("usedAt") OffsetDateTime usedAt);
}
