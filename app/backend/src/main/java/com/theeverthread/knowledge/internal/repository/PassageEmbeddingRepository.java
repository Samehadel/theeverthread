package com.theeverthread.knowledge.internal.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Repository
@RequiredArgsConstructor
public class PassageEmbeddingRepository {
    private final JdbcTemplate jdbc;

    public record Ticket(long id, long version, String content) {}

    public List<Ticket> pending(long afterId, String model) {
        return jdbc.query("""
                SELECT ID, VERSION, CONTENT FROM KNOWLEDGE_TICKET T
                WHERE T.ID > ? AND NOT EXISTS (
                    SELECT 1 FROM KNOWLEDGE_PASSAGE_EMBEDDING E
                    WHERE E.TICKET_ID = T.ID AND E.TICKET_VERSION = T.VERSION AND E.MODEL_NAME = ?
                )
                ORDER BY ID LIMIT 4
                """, (row, index) -> new Ticket(row.getLong(1), row.getLong(2), row.getString(3)),
                afterId, model);
    }

    public Map<String, String> cached(long ticketId, String model) {
        Map<String, String> cached = new HashMap<>();
        jdbc.query("""
                SELECT PASSAGE, EMBEDDING::text FROM KNOWLEDGE_PASSAGE_EMBEDDING
                WHERE TICKET_ID = ? AND MODEL_NAME = ?
                """, (RowCallbackHandler) row -> cached.put(row.getString(1), row.getString(2)), ticketId, model);
        return cached;
    }

    @Transactional
    public void store(Ticket ticket, String model, List<String> passages, List<String> embeddings) {
        var version = jdbc.query("SELECT VERSION FROM KNOWLEDGE_TICKET WHERE ID = ? FOR UPDATE",
                (row, index) -> row.getLong(1), ticket.id());
        if (version.isEmpty() || version.getFirst() != ticket.version()) return;
        jdbc.update("DELETE FROM KNOWLEDGE_PASSAGE_EMBEDDING WHERE TICKET_ID = ?", ticket.id());
        for (int i = 0; i < passages.size(); i++) {
            jdbc.update("""
                    INSERT INTO KNOWLEDGE_PASSAGE_EMBEDDING
                        (TICKET_ID, TICKET_VERSION, PASSAGE_NUMBER, PASSAGE, EMBEDDING, MODEL_NAME)
                    VALUES (?, ?, ?, ?, CAST(? AS vector), ?)
                    """, ticket.id(), ticket.version(), i, passages.get(i), embeddings.get(i), model);
        }
    }
}
