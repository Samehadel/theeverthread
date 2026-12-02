package com.theeverthread.identity.internal.repository;

import com.theeverthread.identity.internal.entity.EmailDeliveryStatus;
import com.theeverthread.identity.internal.entity.VerificationEmailEntity;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface VerificationEmailRepository extends JpaRepository<VerificationEmailEntity, Long> {
    @Query(
            """
            select e.accountId from VerificationEmailEntity e
            where e.latestEmailId is null and e.status in :statuses and e.nextAttemptAt <= :now
            order by e.nextAttemptAt, e.accountId
            """)
    List<Long> due(Collection<EmailDeliveryStatus> statuses, Instant now, Pageable page);

    @Modifying
    @Query("delete from VerificationEmailEntity e where e.accountId = :id")
    void deleteAbandoned(Long id);
}
