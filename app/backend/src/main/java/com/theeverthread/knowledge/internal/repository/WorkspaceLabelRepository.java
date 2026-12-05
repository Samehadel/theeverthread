package com.theeverthread.knowledge.internal.repository;

import com.theeverthread.knowledge.internal.entity.TicketEntity;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.Optional;

public interface WorkspaceLabelRepository extends Repository<TicketEntity, Long> {
    @Query(value = """
            SELECT NAME FROM KNOWLEDGE_WORKSPACE_LABEL
            WHERE WORKSPACE_ID = :workspace AND REUSABLE ORDER BY LABEL_KEY
            """, nativeQuery = true)
    List<String> names(Long workspace);

    @Query(value = """
            SELECT min(LABEL.NAME) FROM KNOWLEDGE_TICKET T
            CROSS JOIN LATERAL jsonb_array_elements_text(T.MANUAL_LABELS::jsonb) AS LABEL(NAME)
            WHERE T.WORKSPACE_ID = :workspace
            GROUP BY lower(LABEL.NAME) ORDER BY lower(LABEL.NAME)
            """, nativeQuery = true)
    List<String> assignedNames(Long workspace);

    @Query(value = """
            SELECT NAME FROM KNOWLEDGE_WORKSPACE_LABEL
            WHERE WORKSPACE_ID = :workspace AND LABEL_KEY = :key AND REUSABLE
            """, nativeQuery = true)
    Optional<String> name(Long workspace, String key);

    @Modifying
    @Query(value = """
            INSERT INTO KNOWLEDGE_WORKSPACE_LABEL AS LABEL (WORKSPACE_ID, LABEL_KEY, NAME, REUSABLE)
            VALUES (:workspace, :key, :name, TRUE)
            ON CONFLICT (WORKSPACE_ID, LABEL_KEY) DO UPDATE
                SET NAME = EXCLUDED.NAME, REUSABLE = TRUE
                WHERE NOT LABEL.REUSABLE
            """, nativeQuery = true)
    void register(Long workspace, String key, String name);
}
