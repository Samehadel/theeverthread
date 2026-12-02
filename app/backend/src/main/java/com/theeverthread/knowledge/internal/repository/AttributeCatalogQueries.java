package com.theeverthread.knowledge.internal.repository;

import com.theeverthread.knowledge.internal.entity.TicketEntity;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import java.util.List;

public interface AttributeCatalogQueries extends Repository<TicketEntity, Long> {
    @Query(value = """
            SELECT ID, DESCRIPTION AS VALUE FROM KNOWLEDGE_ATTRIBUTE WHERE ACTIVE ORDER BY SORT_ORDER, ID
            """, nativeQuery = true)
    List<Entry> definitions();

    @Query(value = """
            SELECT ID, DISPLAY_LABEL AS VALUE FROM KNOWLEDGE_ATTRIBUTE ORDER BY SORT_ORDER, ID
            """, nativeQuery = true)
    List<Entry> labels();

    interface Entry {
        String getId();
        String getValue();
    }
}
