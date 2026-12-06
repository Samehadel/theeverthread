package com.theeverthread.knowledge.internal.service;

import com.theeverthread.knowledge.internal.repository.PassageEmbeddingRepository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

@Component
public class KnowledgeEmbeddings {
    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(KnowledgeEmbeddings.class);
    private final int dimensions;
    private final String modelName;
    private long lastIndexedId;
    private final boolean enabled;
    private final PassageEmbeddingRepository repository;
    private final JsonMapper json;
    private final org.springframework.ai.embedding.EmbeddingModel model;

    KnowledgeEmbeddings(
            @Value("${theeverthread.knowledge.embeddings.enabled:false}") boolean enabled,
            @Value("${spring.ai.openai.embedding.model}") String modelName,
            @Value("${spring.ai.openai.embedding.dimensions}") int dimensions,
            @org.springframework.context.annotation.Lazy
            @org.springframework.beans.factory.annotation.Qualifier("knowledgeEmbeddingModel")
            org.springframework.ai.embedding.EmbeddingModel model,
            PassageEmbeddingRepository repository, JsonMapper json) {
        this.enabled = enabled;
        this.modelName = modelName;
        this.dimensions = dimensions;
        this.model = model;
        this.repository = repository;
        if (enabled && dimensions != 512) {
            throw new IllegalArgumentException("Knowledge embeddings require 512 dimensions");
        }
        this.json = json;
    }

    public String query(String query) {
        if (!enabled) return "";
        try {
            return vectors(List.of(query)).getFirst();
        } catch (RuntimeException failure) {
            reportFailure("Query embedding", failure);
            return "";
        }
    }

    @Scheduled(fixedDelayString = "${theeverthread.knowledge.embeddings.delay:60000}")
    public void index() {
        if (!enabled) return;
        var tickets = repository.pending(lastIndexedId, modelName);
        if (tickets.size() < 4) lastIndexedId = 0;
        else lastIndexedId = tickets.getLast().id();
        for (var ticket : tickets) {
            try {
                var passages = passages(json.readTree(ticket.content()));
                var labels = json.readValue(ticket.manualLabels(), String[].class);
                if (labels.length > 0) {
                    passages.add("Labels: " + String.join(", ", labels));
                }
                var embeddings = reuseVectors(ticket.id(), passages);
                repository.store(ticket, modelName, passages, embeddings);
            } catch (RuntimeException failure) {
                reportFailure("Ticket " + ticket.id() + " embedding", failure);
            }
        }
    }

    private void reportFailure(String operation, RuntimeException failure) {
        if (failure instanceof org.springframework.web.client.RestClientResponseException response) {
            log.warn("{} failed with provider HTTP {} for {}; verify the API project's model access and billing. Indexing will retry.",
                    operation, response.getStatusCode().value(), modelName);
        } else {
            log.warn("{} failed ({}); indexing will retry. Check connectivity and embedding response configuration.",
                    operation, failure.getClass().getSimpleName());
        }
    }

    private List<String> reuseVectors(long ticketId, List<String> passages) {
        var cached = repository.cached(ticketId, modelName);
        var missing = passages.stream().distinct().filter(text -> !cached.containsKey(text)).toList();
        if (!missing.isEmpty()) {
            var generated = vectors(missing);
            for (int i = 0; i < missing.size(); i++) cached.put(missing.get(i), generated.get(i));
        }
        return passages.stream().map(cached::get).toList();
    }

    private static List<String> passages(JsonNode content) {
        var title = content.path("title").asText();
        var passages = new ArrayList<String>();
        var text = new StringBuilder(content.path("capture").asText(""));
        for (var block : content.path("details")) text.append("\n\n").append(block.path("text").asText());
        var body = text.toString();
        for (int start = 0; start < body.length();) {
            int end = Math.min(start + 1800, body.length());
            if (end < body.length() && Character.isHighSurrogate(body.charAt(end - 1))) end--;
            passages.add(title + "\n\n" + body.substring(start, end));
            if (end == body.length()) break;
            start = end - 160;
            if (Character.isLowSurrogate(body.charAt(start))) start--;
        }
        return passages;
    }

    private List<String> vectors(List<String> inputs) {
        var response = model.embed(inputs);
        if (response.size() != inputs.size())
            throw new IllegalArgumentException("Invalid embedding response");
        var vectors = new ArrayList<String>();
        for (var vector : response) {
            if (vector.length != dimensions) throw new IllegalArgumentException("Invalid embedding dimension");
            var values = new ArrayList<Double>();
            for (var coordinate : vector) {
                double value = coordinate;
                if (!Double.isFinite(value)) throw new IllegalArgumentException("Invalid embedding coordinate");
                values.add(value);
            }
            double norm = Math.sqrt(values.stream().mapToDouble(value -> value * value).sum());
            if (!(norm > 0) || !Double.isFinite(norm)) throw new IllegalArgumentException("Invalid embedding norm");
            vectors.add("[" + String.join(",", values.stream()
                    .map(value -> Double.toString(value / norm)).toList()) + "]");
        }
        return vectors;
    }

}
