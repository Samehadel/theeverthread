package com.theeverthread.knowledge.internal.mcp;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

interface McpTicketDraftRepository extends JpaRepository<McpTicketDraft, UUID> {
    Optional<McpTicketDraft> findByAuthorIdAndSubmissionId(Long authorId, UUID submissionId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from McpTicketDraft d where d.id = :id and d.authorId = :authorId")
    Optional<McpTicketDraft> lockForAuthor(UUID id, Long authorId);

    Optional<McpTicketDraft> findByIdAndAuthorId(UUID id, Long authorId);

    @Modifying
    @Query(value = """
            insert into KNOWLEDGE_MCP_DRAFT
                (ID, AUTHOR_ID, WORKSPACE_ID, SUBMISSION_ID, FINGERPRINT, PAYLOAD, EXPIRES_AT)
            values (:id, :authorId, :workspaceId, :submissionId, :fingerprint, :payload, :expiresAt)
            on conflict (AUTHOR_ID, SUBMISSION_ID) do nothing
            """, nativeQuery = true)
    void insert(UUID id, Long authorId, Long workspaceId, UUID submissionId,
            String fingerprint, String payload, Instant expiresAt);

    @Modifying
    @Query("update McpTicketDraft d set d.payload = null where d.payload is not null and d.expiresAt <= :now")
    void clearExpiredPayloads(Instant now);
}
