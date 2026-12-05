package com.theeverthread.knowledge.internal.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Repository
@RequiredArgsConstructor
public class PassageEmbeddingRepository {
    private final PassageEmbeddingQueries queries;

    public record Ticket(long id, long version, String content, String manualLabels) {}

    public List<Ticket> pending(long afterId, String model) {
        return queries.pending(afterId, model).stream()
                .map(row -> new Ticket(row.getId(), row.getVersion(), row.getContent(), row.getManualLabels()))
                .toList();
    }

    public Map<String, String> cached(long ticketId, String model) {
        Map<String, String> cached = new HashMap<>();
        queries.cached(ticketId, model)
                .forEach(row -> cached.put(row.getPassage(), row.getEmbedding()));
        return cached;
    }

    @Transactional
    public void store(Ticket ticket, String model, List<String> passages, List<String> embeddings) {
        var version = queries.lockVersion(ticket.id());
        if (version.isEmpty() || version.get() != ticket.version()) {
            return;
        }
        queries.deletePassages(ticket.id());
        for (int i = 0; i < passages.size(); i++) {
            queries.insertPassage(ticket.id(), ticket.version(), i, passages.get(i), embeddings.get(i), model);
        }
    }
}
