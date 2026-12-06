package com.theeverthread.knowledge.internal.mcp;

import com.theeverthread.identity.api.service.IdentityService;
import com.theeverthread.knowledge.api.dto.CreateTicketRequest;
import com.theeverthread.knowledge.api.dto.TicketContent;
import com.theeverthread.knowledge.api.exception.KnowledgeException;
import com.theeverthread.knowledge.api.service.KnowledgeService;
import com.theeverthread.knowledge.internal.service.TicketRules;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/** Stores an immutable draft until its author approves it using the browser session. */
@Service
@ConditionalOnProperty(name = "theeverthread.mcp.enabled", havingValue = "true")
public class McpTicketReviews {
    private static final Duration REVIEW_WINDOW = Duration.ofHours(24);

    private final McpTicketDraftRepository drafts;
    private final IdentityService identity;
    private final KnowledgeService knowledge;
    private final JsonMapper json;
    private final Clock clock;
    private final URI origin;

    public McpTicketReviews(McpTicketDraftRepository drafts, IdentityService identity,
            KnowledgeService knowledge, JsonMapper json, Clock clock,
            @Value("${theeverthread.registration.public-origin}") URI origin) {
        this.drafts = drafts;
        this.identity = identity;
        this.knowledge = knowledge;
        this.json = json;
        this.clock = clock;
        this.origin = origin;
    }

    @Transactional
    public Submission prepare(Long authorId, Long workspaceId, UUID submissionId,
            String title, String capture, String details, List<String> labels) {
        var author = identity.activeAccount(authorId);
        var workspace = identity.current(author.email(), workspaceId);
        if (submissionId == null) TicketRules.invalid("A submission ID is required.");
        TicketRules.text(capture, 1000, "Capture");
        var content = new TicketContent(title, capture, "Knowledge", List.of(
                new TicketContent.DetailBlock("paragraph",
                        TicketRules.meaningful(details) ? details : capture, null, null)));
        var request = new CreateTicketRequest(submissionId, content, labels);
        // Validate and normalize the same fields that will be committed after confirmation.
        var checked = knowledge.validateSubmission(request);
        String payload = json.writeValueAsString(checked);
        String fingerprint = hash(payload);
        drafts.insert(UUID.randomUUID(), authorId, workspaceId, submissionId,
                fingerprint, payload, clock.instant().plus(REVIEW_WINDOW));
        var draft = drafts.findByAuthorIdAndSubmissionId(authorId, submissionId).orElseThrow();
        if (!draft.getWorkspaceId().equals(workspaceId) || !draft.getFingerprint().equals(fingerprint)) {
            throw new KnowledgeException(409, "SUBMISSION_CONFLICT",
                    "This submission already has a different draft. Start a new submission to change it.");
        }
        checkExpiry(draft);
        return new Submission(workspace.workspaceName(),
                draft.getTicketId() == null ? "REVIEW_REQUIRED" : "PUBLISHED", link(draft));
    }

    @Transactional
    public Review review(String email, UUID id) {
        var account = identity.current(email);
        var draft = drafts.findByIdAndAuthorId(id, account.id()).orElseThrow(McpTicketReviews::notFound);
        var workspace = identity.current(email, draft.getWorkspaceId());
        checkExpiry(draft);
        return new Review(workspace.workspaceName(), workspace.workspaceId().toString(),
                draft.getTicketId() == null ? request(draft) : null,
                draft.getTicketId() == null ? null : link(draft));
    }

    @Transactional
    public Submission publish(String email, UUID id) {
        var account = identity.current(email);
        var draft = drafts.lockForAuthor(id, account.id()).orElseThrow(McpTicketReviews::notFound);
        var workspace = identity.current(email, draft.getWorkspaceId());
        checkExpiry(draft);
        if (draft.getTicketId() == null) {
            var result = knowledge.create(email, workspace.workspaceId(), request(draft));
            draft.setTicketId(result.id());
            draft.setPayload(null);
        }
        return new Submission(workspace.workspaceName(), "PUBLISHED", link(draft));
    }

    @Scheduled(cron = "0 10 * * * *")
    @Transactional
    public void clearExpiredDraftContent() {
        drafts.clearExpiredPayloads(clock.instant());
    }

    private CreateTicketRequest request(McpTicketDraft draft) {
        return json.readValue(draft.getPayload(), CreateTicketRequest.class);
    }

    private String link(McpTicketDraft draft) {
        if (draft.getTicketId() == null) {
            return origin.resolve("/knowledge/chat-review/" + draft.getId()).toString();
        }
        return UriComponentsBuilder.fromUri(origin)
                .replacePath("/knowledge/tickets/" + draft.getTicketId())
                .queryParam("workspace", draft.getWorkspaceId()).build().toUriString();
    }

    private void checkExpiry(McpTicketDraft draft) {
        if (draft.getTicketId() == null && !draft.getExpiresAt().isAfter(clock.instant())) {
            throw new KnowledgeException(410, "REVIEW_EXPIRED",
                    "This draft expired. Start a new submission from your chat.");
        }
    }

    private static KnowledgeException notFound() {
        return new KnowledgeException(404, "REVIEW_NOT_FOUND", "This draft is unavailable for this account.");
    }

    private static String hash(String payload) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    public record Review(String workspaceName, String workspaceId, CreateTicketRequest draft, String ticketUrl) {}

    public record Submission(String workspaceName, String status, String url) {}
}
