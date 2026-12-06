package com.theeverthread.knowledge.internal.repository;

import com.theeverthread.knowledge.api.dto.TicketSummary;
import com.theeverthread.knowledge.internal.service.TicketCursor;

import lombok.RequiredArgsConstructor;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;

import java.util.List;

@Repository
@RequiredArgsConstructor
public class TicketSummaryRepository {
    private final TicketSummaryQueries queries;

    @Value("${spring.ai.openai.embedding.model}")
    private String embeddingModel;

    public record RankedTicket(TicketSummary summary, double relevance) {}

    public record Evidence(Long id, String title, String capture, String details, List<String> manualLabels) {}

    public List<TicketSummary> browse(Long workspace, String type, String label, TicketCursor cursor, int limit) {
        return queries.browse(workspace, type, label, cursor == null ? null : cursor.createdAt(),
                        cursor == null ? null : cursor.id(), limit)
                .stream()
                .map(row -> summary(row, null))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<RankedTicket> search(
            Long workspace, String query, String vector, String type, String label, String exactLabel,
            TicketCursor cursor, int limit) {
        configureVectorScan(vector);
        return queries.search(workspace, query, vector, embeddingModel, type, label, exactLabel,
                        cursor == null ? null : cursor.createdAt(),
                        cursor == null ? null : cursor.id(),
                        cursor == null ? null : cursor.relevance(), limit)
                .stream()
                .map(row -> new RankedTicket(summary(row, row.getMatchPreview()), row.getRelevance()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<Evidence> evidence(Long workspace, String question, String vector, String exactLabel, int limit) {
        configureVectorScan(vector);
        return queries.evidence(workspace, question, vector, embeddingModel, "", "", exactLabel, limit).stream()
                .map(row -> new Evidence(row.getId(), row.getTitle(), row.getCapture(), row.getDetails(), strings(row.getManualLabels())))
                .toList();
    }

    private void configureVectorScan(String vector) {
        if (!vector.isEmpty()) queries.configureVectorScan();
    }

    private static TicketSummary summary(TicketSummaryQueries.SummaryRow row, String matchPreview) {
        return new TicketSummary(
                row.getId(), row.getTitle(), row.getCapturePreview(), row.getDetailsType(),
                row.getAuthorName(), row.getCreatedAt(), row.getClassificationStatus(),
                strings(row.getAttributes()), strings(row.getManualLabels()), matchPreview);
    }

    private static List<String> strings(String json) {
        return List.of(JsonMapper.shared().readValue(json, String[].class));
    }
}
