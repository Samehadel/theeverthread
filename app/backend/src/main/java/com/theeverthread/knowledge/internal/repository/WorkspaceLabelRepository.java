package com.theeverthread.knowledge.internal.repository;

import com.theeverthread.knowledge.internal.entity.TicketEntity;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.Optional;

public interface WorkspaceLabelRepository extends Repository<TicketEntity, Long> {
    @Query(value = """
            SELECT NAME, COLOR FROM KNOWLEDGE_WORKSPACE_LABEL
            WHERE WORKSPACE_ID = :workspace AND REUSABLE ORDER BY LABEL_KEY
            """, nativeQuery = true)
    List<LabelRow> labels(Long workspace);

    @Query(value = """
            SELECT min(ASSIGNMENT.NAME) AS NAME, min(SHARED.COLOR) AS COLOR
            FROM KNOWLEDGE_TICKET T
            CROSS JOIN LATERAL jsonb_array_elements_text(T.MANUAL_LABELS::jsonb) AS ASSIGNMENT(NAME)
            LEFT JOIN KNOWLEDGE_WORKSPACE_LABEL SHARED
                ON SHARED.WORKSPACE_ID = T.WORKSPACE_ID AND SHARED.REUSABLE
                AND SHARED.LABEL_KEY = lower(ASSIGNMENT.NAME)
            WHERE T.WORKSPACE_ID = :workspace
            GROUP BY lower(ASSIGNMENT.NAME) ORDER BY lower(ASSIGNMENT.NAME)
            """, nativeQuery = true)
    List<LabelRow> assignedLabels(Long workspace);

    @Query(value = """
            SELECT NAME, COLOR FROM KNOWLEDGE_WORKSPACE_LABEL
            WHERE WORKSPACE_ID = :workspace AND LABEL_KEY = :key AND REUSABLE
            """, nativeQuery = true)
    Optional<LabelRow> label(Long workspace, String key);

    @Modifying
    @Query(value = """
            INSERT INTO KNOWLEDGE_WORKSPACE_LABEL AS LABEL (WORKSPACE_ID, LABEL_KEY, NAME, COLOR, REUSABLE)
            VALUES (:workspace, :key, :name, :color, TRUE)
            ON CONFLICT (WORKSPACE_ID, LABEL_KEY) DO UPDATE
                SET NAME = EXCLUDED.NAME, COLOR = EXCLUDED.COLOR, REUSABLE = TRUE
                WHERE NOT LABEL.REUSABLE
            """, nativeQuery = true)
    void register(Long workspace, String key, String name, String color);

    interface LabelRow {
        String getName();
        String getColor();
    }
}
