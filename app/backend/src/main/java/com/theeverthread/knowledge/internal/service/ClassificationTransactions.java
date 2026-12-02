package com.theeverthread.knowledge.internal.service;

import com.theeverthread.knowledge.api.dto.TicketContent;
import com.theeverthread.knowledge.internal.repository.ClassificationQueries;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ClassificationTransactions {
    private final ClassificationQueries queries;
    private final JsonMapper json;

    public record Work(Long id, UUID token, TicketContent content) {}

    /** Durable leases recover abandoned work; token checks fence late worker responses. */
    @Transactional
    public Work claim() {
        queries.expireExhausted();
        var token = UUID.randomUUID();
        return queries.claim(token)
                .map(row -> new Work(row.getId(), token, json.readValue(row.getContent(), TicketContent.class)))
                .orElse(null);
    }

    @Transactional
    public void complete(Work work, List<String> attributes, Map<String, String> definitions) {
        var valid = AttributeCatalog.validate(attributes, definitions);
        queries.complete(work.id(), work.token(), json.writeValueAsString(valid),
                AttributeCatalog.version(definitions));
    }

    @Transactional
    public void fail(Work work) {
        queries.fail(work.id(), work.token());
    }
}
