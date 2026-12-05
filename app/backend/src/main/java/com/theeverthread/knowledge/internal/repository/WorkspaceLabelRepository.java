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
            WHERE WORKSPACE_ID = :workspace ORDER BY LABEL_KEY
            """, nativeQuery = true)
    List<String> names(Long workspace);

    @Query(value = """
            SELECT NAME FROM KNOWLEDGE_WORKSPACE_LABEL
            WHERE WORKSPACE_ID = :workspace AND LABEL_KEY = :key
            """, nativeQuery = true)
    Optional<String> name(Long workspace, String key);

    @Modifying
    @Query(value = """
            INSERT INTO KNOWLEDGE_WORKSPACE_LABEL (WORKSPACE_ID, LABEL_KEY, NAME)
            VALUES (:workspace, :key, :name)
            ON CONFLICT (WORKSPACE_ID, LABEL_KEY) DO NOTHING
            """, nativeQuery = true)
    void register(Long workspace, String key, String name);
}
