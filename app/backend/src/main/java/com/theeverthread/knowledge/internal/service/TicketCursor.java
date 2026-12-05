package com.theeverthread.knowledge.internal.service;

import com.google.common.hash.Hashing;
import com.theeverthread.knowledge.api.exception.KnowledgeException;

import com.fasterxml.jackson.annotation.JsonInclude;

import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

/** Versioned pagination context; tenant authorization is always resolved independently. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TicketCursor(
        int version,
        Instant createdAt,
        Long id,
        String detailsType,
        Long workspaceId,
        String queryHash,
        String labelKey,
        Double relevance) {
    public static TicketCursor browse(Instant createdAt, Long id, String type, Long workspaceId, String labelKey) {
        return new TicketCursor(2, createdAt, id, type, labelKey == null ? null : workspaceId, null, labelKey, null);
    }

    public static TicketCursor search(
            Instant createdAt, Long id, String type, Long workspaceId, String query, String labelKey, double rank) {
        return new TicketCursor(3, createdAt, id, type, workspaceId, hash(query), labelKey, rank);
    }

    public static TicketCursor decode(String encoded, String type, Long workspaceId, String query, String labelKey) {
        if (encoded == null) return null;
        try {
            if (encoded.isBlank() || encoded.length() > 1024 || !encoded.matches("[A-Za-z0-9_-]+"))
                throw new IllegalArgumentException();
            var cursor =
                    JsonMapper.shared()
                            .readValue(Base64.getUrlDecoder().decode(encoded), TicketCursor.class);
            if (!cursor.matches(workspaceId, query, labelKey)
                    || cursor.createdAt() == null
                    || cursor.id() == null
                    || cursor.id() <= 0
                    || cursor.detailsType() == null
                    || !cursor.detailsType().equals(type)
                    || cursor.createdAt().isBefore(Instant.EPOCH)
                    || cursor.createdAt().isAfter(Instant.parse("9999-12-31T23:59:59Z")))
                throw new IllegalArgumentException();
            return cursor;
        } catch (RuntimeException exception) {
            throw new KnowledgeException(
                    400, "INVALID_CURSOR", "Invalid pagination cursor for this selection.");
        }
    }

    private boolean matches(Long workspace, String query, String label) {
        if (!java.util.Objects.equals(label, labelKey)) return false;
        if (query.isEmpty()) return version == 2 && (label == null || workspace.equals(workspaceId));
        return version == 3
                && workspace.equals(workspaceId)
                && hash(query).equals(queryHash)
                && relevance != null
                && Double.isFinite(relevance)
                && relevance >= 0
                && relevance < 3;
    }

    private static String hash(String query) {
        return Hashing.sha256().hashString(query, StandardCharsets.UTF_8).toString();
    }

    public String encode() {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(JsonMapper.shared().writeValueAsBytes(this));
    }
}
