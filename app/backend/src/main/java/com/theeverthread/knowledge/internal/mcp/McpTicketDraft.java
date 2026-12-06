package com.theeverthread.knowledge.internal.mcp;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "KNOWLEDGE_MCP_DRAFT")
@Getter
@Setter
class McpTicketDraft {
    @Id
    private UUID id;
    private Long authorId;
    private Long workspaceId;
    private UUID submissionId;
    private String fingerprint;
    private String payload;
    private Instant expiresAt;
    private Long ticketId;
}
