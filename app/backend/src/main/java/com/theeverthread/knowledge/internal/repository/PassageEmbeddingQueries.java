package com.theeverthread.knowledge.internal.repository;

import com.theeverthread.knowledge.internal.entity.TicketEntity;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.Optional;

public interface PassageEmbeddingQueries extends Repository<TicketEntity, Long> {
    @Query(value = """
            SELECT ID, VERSION, CONTENT, MANUAL_LABELS AS "manualLabels" FROM KNOWLEDGE_TICKET T
            WHERE T.ID > :afterId AND NOT EXISTS (
                SELECT 1 FROM KNOWLEDGE_PASSAGE_EMBEDDING E
                WHERE E.TICKET_ID = T.ID AND E.TICKET_VERSION = T.VERSION AND E.MODEL_NAME = :model
            )
            ORDER BY ID LIMIT 4
            """, nativeQuery = true)
    List<PendingTicket> pending(long afterId, String model);

    @Query(value = """
            SELECT PASSAGE, CAST(EMBEDDING AS text) AS EMBEDDING FROM KNOWLEDGE_PASSAGE_EMBEDDING
            WHERE TICKET_ID = :ticketId AND MODEL_NAME = :model
            """, nativeQuery = true)
    List<CachedPassage> cached(long ticketId, String model);

    @Query(value = "SELECT VERSION FROM KNOWLEDGE_TICKET WHERE ID = :ticketId FOR UPDATE", nativeQuery = true)
    Optional<Long> lockVersion(long ticketId);

    @Modifying
    @Query(value = "DELETE FROM KNOWLEDGE_PASSAGE_EMBEDDING WHERE TICKET_ID = :ticketId", nativeQuery = true)
    void deletePassages(long ticketId);

    @Modifying
    @Query(value = """
            INSERT INTO KNOWLEDGE_PASSAGE_EMBEDDING
                (TICKET_ID, TICKET_VERSION, PASSAGE_NUMBER, PASSAGE, EMBEDDING, MODEL_NAME)
            VALUES (:ticketId, :version, :number, :passage, CAST(:embedding AS vector), :model)
            """, nativeQuery = true)
    void insertPassage(long ticketId, long version, int number, String passage, String embedding, String model);

    interface PendingTicket {
        long getId();
        long getVersion();
        String getContent();
        String getManualLabels();
    }

    interface CachedPassage {
        String getPassage();
        String getEmbedding();
    }
}
