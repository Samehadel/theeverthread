package com.theeverthread.knowledge.internal.repository;

import com.theeverthread.knowledge.internal.entity.TicketEntity;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import java.util.Optional;
import java.util.UUID;

public interface ClassificationQueries extends Repository<TicketEntity, Long> {
    @Modifying
    @Query(value = """
            UPDATE KNOWLEDGE_TICKET SET CLASSIFICATION_STATUS='FAILED', LEASE_TOKEN=NULL, LEASE_UNTIL=NULL
            WHERE CLASSIFICATION_STATUS='PROCESSING' AND LEASE_UNTIL < CURRENT_TIMESTAMP AND ATTEMPTS >= 3
            """, nativeQuery = true)
    void expireExhausted();

    @Query(value = """
            WITH candidate AS (
                SELECT ID FROM KNOWLEDGE_TICKET
                WHERE ATTEMPTS < 3 AND (
                    (CLASSIFICATION_STATUS IN ('PENDING', 'RETRYING') AND NEXT_ATTEMPT_AT <= CURRENT_TIMESTAMP)
                    OR (CLASSIFICATION_STATUS='PROCESSING' AND LEASE_UNTIL < CURRENT_TIMESTAMP))
                ORDER BY NEXT_ATTEMPT_AT, ID LIMIT 1 FOR UPDATE SKIP LOCKED
            ), claimed AS (
                UPDATE KNOWLEDGE_TICKET t SET CLASSIFICATION_STATUS='PROCESSING', ATTEMPTS=t.ATTEMPTS+1,
                    LEASE_TOKEN=:token, LEASE_UNTIL=CURRENT_TIMESTAMP + INTERVAL '2 minutes'
                FROM candidate c WHERE t.ID=c.ID RETURNING t.ID, t.CONTENT
            )
            SELECT ID, CONTENT FROM claimed
            """, nativeQuery = true)
    Optional<ClaimedTicket> claim(UUID token);

    @Modifying
    @Query(value = """
            UPDATE KNOWLEDGE_TICKET SET ATTRIBUTES=:attributes, CLASSIFICATION_VERSION=:version,
                CLASSIFICATION_STATUS='COMPLETE', LEASE_TOKEN=NULL, LEASE_UNTIL=NULL
            WHERE ID=:id AND LEASE_TOKEN=:token
            """, nativeQuery = true)
    void complete(Long id, UUID token, String attributes, String version);

    @Modifying
    @Query(value = """
            UPDATE KNOWLEDGE_TICKET SET CLASSIFICATION_STATUS=CASE WHEN ATTEMPTS >= 3 THEN 'FAILED' ELSE 'RETRYING' END,
                NEXT_ATTEMPT_AT=CURRENT_TIMESTAMP + ATTEMPTS * INTERVAL '30 seconds', LEASE_TOKEN=NULL, LEASE_UNTIL=NULL
            WHERE ID=:id AND LEASE_TOKEN=:token
            """, nativeQuery = true)
    void fail(Long id, UUID token);

    interface ClaimedTicket {
        Long getId();
        String getContent();
    }
}
