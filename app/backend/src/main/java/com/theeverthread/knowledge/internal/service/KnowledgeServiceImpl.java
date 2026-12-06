package com.theeverthread.knowledge.internal.service;

import com.theeverthread.identity.api.service.IdentityService;
import com.theeverthread.knowledge.api.dto.*;
import com.theeverthread.knowledge.api.exception.KnowledgeException;
import com.theeverthread.knowledge.api.service.KnowledgeService;
import com.theeverthread.knowledge.internal.entity.TicketEntity;
import com.theeverthread.knowledge.internal.mapper.TicketMapper;
import com.theeverthread.knowledge.internal.repository.TicketRepository;
import com.theeverthread.knowledge.internal.repository.TicketSummaryRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class KnowledgeServiceImpl implements KnowledgeService {
    private static final int MAX_SEARCH_LENGTH = 200;
    private static final int MAX_QUESTION_LENGTH = 1000;
    private static final int MAX_ANSWER_LENGTH = 8000;
    private static final int MAX_EVIDENCE_TICKETS = 6;

    private final IdentityService identity;
    private final TicketRepository tickets;
    private final TicketMapper mapper;
    private final TicketSummaryRepository summaries;
    private final JsonMapper json;
    private final Clock clock;
    private final KnowledgeAi ai;
    private final KnowledgeEmbeddings embeddings;
    private final AttributeCatalog catalog;
    private final WorkspaceLabels labels;

    @Override
    @Transactional(readOnly = true)
    public Map<String, String> attributes(String email, Long workspaceId) {
        identity.current(email, workspaceId);
        return catalog.labels();
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkspaceLabel> manualLabels(String email, Long workspaceId, boolean assigned) {
        var account = identity.current(email, workspaceId);
        return labels.names(account.workspaceId(), assigned);
    }

    @Override
    @Transactional
    public WorkspaceLabel createWorkspaceLabel(String email, Long workspaceId, WorkspaceLabel request) {
        var account = identity.current(email, workspaceId);
        return labels.register(account.workspaceId(), request);
    }

    @Override
    @Transactional
    public WorkspaceLabel updateWorkspaceLabel(String email, Long workspaceId, String name, WorkspaceLabel request) {
        var account = identity.current(email, workspaceId);
        return labels.update(account.workspaceId(), name, request);
    }

    @Override
    @Transactional
    public WorkspaceLabel deleteWorkspaceLabel(String email, Long workspaceId, String name) {
        var account = identity.current(email, workspaceId);
        return labels.delete(account.workspaceId(), name);
    }

    @Override
    public CreateTicketRequest validateSubmission(CreateTicketRequest request) {
        validateSubmissionContent(request);
        return new CreateTicketRequest(request.submissionId(), request.content(),
                List.copyOf(WorkspaceLabels.normalize(request.manualLabels()).values()));
    }

    private static void validateSubmissionContent(CreateTicketRequest request) {
        if (request == null || request.submissionId() == null) {
            TicketRules.invalid("A submission ID is required.");
        }
        TicketRules.validate(request.content());
    }

    @Override
    @Transactional
    public TicketView create(String email, Long workspaceId, CreateTicketRequest request) {
        var account = identity.current(email, workspaceId);
        validateSubmissionContent(request);
        var requestedLabels = WorkspaceLabels.normalize(request.manualLabels());
        if (!requestedLabels.isEmpty()) labels.lockWorkspace(account.workspaceId());
        // Serialize simultaneous retries for this author/key; the unique constraint is a second
        // guard.
        tickets.lockSubmission(account.id() + ":" + request.submissionId());
        var existing = tickets.findByAuthorIdAndSubmissionId(account.id(), request.submissionId());
        if (existing.isPresent()) {
            if (!existing.get().getWorkspaceId().equals(workspaceId)
                    || !mapper.content(existing.get().getSubmissionContent())
                            .equals(request.content())
                    || !WorkspaceLabels.normalize(mapper.stringList(existing.get().getSubmissionLabels()))
                            .keySet().equals(requestedLabels.keySet()))
                throw new KnowledgeException(
                        409,
                        "SUBMISSION_CONFLICT",
                        "This submission was already published with different content. Open the"
                                + " published ticket or start a new capture.");
            return mapper.view(existing.get());
        }
        var ticket = new TicketEntity();
        ticket.setAuthorId(account.id());
        ticket.setWorkspaceId(account.workspaceId());
        ticket.setAuthorName(account.fullName());
        ticket.setSubmissionId(request.submissionId());
        ticket.setContent(json.writeValueAsString(request.content()));
        ticket.setSubmissionContent(ticket.getContent());
        ticket.setManualLabels(json.writeValueAsString(requestedLabels.values()));
        ticket.setSubmissionLabels(ticket.getManualLabels());
        ticket.setCreatedAt(clock.instant());
        ticket.setClassificationStatus("PENDING");
        ticket.setAttributes("[]");
        ticket.setNextAttemptAt(clock.instant());
        return mapper.view(tickets.save(ticket));
    }

    /** Locks the row against edits and worker claims, then fences classification of old content. */
    @Override
    @Transactional
    public TicketView update(String email, Long workspaceId, Long id, UpdateTicketRequest request) {
        var account = identity.current(email, workspaceId);
        // A rename locks the catalog before updating affected ticket rows.
        if (request != null && request.manualLabels() != null) labels.lockWorkspace(account.workspaceId());
        var ticket = editableTicket(id, account.workspaceId(), account.id());
        if (request == null || request.version() == null || request.version() < 0) {
            TicketRules.invalid("A valid ticket version is required.");
        }
        TicketRules.validate(request.content());
        boolean contentChanged = !mapper.content(ticket.getContent()).equals(request.content());
        var requestedLabels = WorkspaceLabels.normalize(request.manualLabels());
        boolean labelsChanged = request.manualLabels() != null
                && !mapper.stringList(ticket.getManualLabels()).equals(List.copyOf(requestedLabels.values()));
        boolean unchanged = !contentChanged && !labelsChanged;
        if (request.version() != ticket.getVersion()) {
            // A lost response can be retried safely without classifying the same content again.
            if (unchanged) {
                return mapper.view(ticket);
            }
            throw new KnowledgeException(
                    409,
                    "TICKET_EDIT_CONFLICT",
                    "This ticket has changed since you opened it. Your edits are still here. Open"
                            + " the latest ticket in another tab to compare before editing again.");
        }
        if (unchanged) {
            return mapper.view(ticket);
        }
        if (labelsChanged) {
            ticket.setManualLabels(json.writeValueAsString(requestedLabels.values()));
        }
        if (contentChanged) {
            ticket.setContent(json.writeValueAsString(request.content()));
            reclassify(ticket);
        }
        ticket.setVersion(ticket.getVersion() + 1);
        return mapper.view(tickets.save(ticket));
    }

    private TicketEntity editableTicket(Long id, Long workspaceId, Long accountId) {
        var ticket =
                tickets.findForUpdate(id, workspaceId)
                        .orElseThrow(
                                () ->
                                        new KnowledgeException(
                                                404,
                                                "TICKET_NOT_FOUND",
                                                "This ticket is unavailable in your workspace."));
        if (!ticket.getAuthorId().equals(accountId)) {
            throw new KnowledgeException(
                    403, "TICKET_EDIT_FORBIDDEN", "Only the creator can edit this ticket.");
        }
        return ticket;
    }

    private void reclassify(TicketEntity ticket) {
        ticket.setClassificationVersion(null);
        ticket.setClassificationStatus("PENDING");
        ticket.setAttributes("[]");
        ticket.setAttempts(0);
        ticket.setNextAttemptAt(clock.instant());
        ticket.setLeaseToken(null);
        ticket.setLeaseUntil(null);
    }

    @Override
    @Transactional(readOnly = true)
    public TicketView get(String email, Long workspaceId, Long id) {
        var account = identity.current(email, workspaceId);
        return tickets.findByIdAndWorkspaceId(id, account.workspaceId())
                .map(mapper::view)
                .orElseThrow(
                        () ->
                                new KnowledgeException(
                                        404,
                                        "TICKET_NOT_FOUND",
                                        "This ticket is unavailable in your workspace."));
    }

    @Override
    @Transactional(readOnly = true)
    public TicketPage browse(
            String email,
            Long workspaceId,
            String detailsType,
            Integer limit,
            String encodedCursor) {
        return search(email, workspaceId, null, detailsType, limit, encodedCursor);
    }

    @Override
    @Transactional(readOnly = true)
    public TicketPage search(
            String email,
            Long workspaceId,
            String query,
            String detailsType,
            String label,
            Integer limit,
            String encodedCursor) {
        var account = identity.current(email, workspaceId);
        var terms = query == null ? "" : query.strip();
        if (terms.length() > MAX_SEARCH_LENGTH || terms.indexOf('\0') >= 0) {
            throw new KnowledgeException(
                    400,
                    "INVALID_SEARCH_QUERY",
                    "Search terms must be at most 200 characters and contain valid text.");
        }
        var type = detailsType == null ? "" : detailsType;
        if (detailsType != null && !TicketRules.TEMPLATES.contains(type))
            TicketRules.invalid("Choose a supported Details type.");
        if (limit != null && limit < 1) TicketRules.invalid("Page size must be positive.");
        int size = limit == null ? 20 : Math.min(limit, 50);
        var labelName = WorkspaceLabels.filterName(label);
        var labelKey = labelName == null ? null : WorkspaceLabels.key(labelName);
        var cursor = TicketCursor.decode(encodedCursor, type, account.workspaceId(), terms, labelKey);
        var labelFilter = labelMatch(labelName);
        if (!terms.isEmpty()) {
            return rankedPage(account.workspaceId(), terms, type, labelKey, labelFilter, cursor, size);
        }
        var rows = summaries.browse(account.workspaceId(), type, labelFilter, cursor, size + 1);
        var items = rows.stream().limit(size).toList();
        String next = null;
        if (rows.size() > size) {
            var last = items.getLast();
            next = TicketCursor.browse(last.createdAt(), last.id(), type, account.workspaceId(), labelKey)
                    .encode();
        }
        return new TicketPage(items, next);
    }

    private String labelMatch(String name) {
        return name == null ? "" : json.writeValueAsString(List.of(name));
    }

    private TicketPage rankedPage(
            Long workspaceId, String terms, String type, String labelKey, String labelFilter,
            TicketCursor cursor, int size) {
        var exactLabel = labelMatch(WorkspaceLabels.queryName(terms));
        var rows = summaries.search(
                workspaceId, terms, embeddings.query(terms), type, labelFilter, exactLabel, cursor, size + 1);
        var items =
                rows.stream()
                        .limit(size)
                        .map(TicketSummaryRepository.RankedTicket::summary)
                        .toList();
        String next = null;
        if (rows.size() > size) {
            var last = items.getLast();
            next =
                    TicketCursor.search(
                                    last.createdAt(),
                                    last.id(),
                                    type,
                                    workspaceId,
                                    terms,
                                    labelKey,
                                    rows.get(size - 1).relevance())
                            .encode();
        }
        return new TicketPage(items, next);
    }

    @Override
    public AskView ask(String email, Long workspaceId, AskRequest request) {
        var account = identity.current(email, workspaceId);
        var question =
                request == null || request.question() == null ? "" : request.question().strip();
        if (!TicketRules.meaningful(question)
                || question.length() > MAX_QUESTION_LENGTH
                || question.indexOf('\0') >= 0) {
            throw new KnowledgeException(
                    400, "INVALID_QUESTION", "Enter a question of at most 1000 characters.");
        }
        var tickets = retrievalEvidence(account.workspaceId(), question);
        if (tickets.isEmpty()) return new AskView(null, List.of());
        var evidence = answerEvidence(tickets);
        AskView response;
        try {
            response = citedAnswer(ai.answer(question, evidence), tickets);
        } catch (RuntimeException exception) {
            throw new KnowledgeException(
                    503,
                    "ASK_UNAVAILABLE",
                    "Workspace answers are unavailable right now. Try again.");
        }
        identity.current(email, workspaceId);
        return response;
    }

    @Override
    public void streamAsk(String email, Long workspaceId, AskRequest request,
            java.util.function.Consumer<AskStreamEvent> emit) {
        var account = identity.current(email, workspaceId);
        var question = request == null || request.question() == null ? "" : request.question().strip();
        if (!TicketRules.meaningful(question) || question.length() > MAX_QUESTION_LENGTH
                || question.indexOf(0) >= 0) {
            throw new KnowledgeException(400, "INVALID_QUESTION", "Enter a question of at most 1000 characters.");
        }
        var tickets = retrievalEvidence(account.workspaceId(), question);
        if (tickets.isEmpty()) {
            emit.accept(new AskStreamEvent(null, new AskView(null, List.of()), null));
            return;
        }
        var evidence = answerEvidence(tickets);
        var header = new StringBuilder();
        var answer = new StringBuilder();
        List<Integer> sources = null;
        var chunks = ai.stream(question, evidence)
                .timeout(java.time.Duration.ofSeconds(45))
                .bufferTimeout(24, java.time.Duration.ofMillis(90))
                .map(parts -> String.join("", parts)).toStream();
        long nextAccessCheck = 0;
        try (chunks) {
            var iterator = chunks.iterator();
            while (iterator.hasNext()) {
                var text = iterator.next();
                if (sources == null) {
                    header.append(text);
                    int newline = header.indexOf("\n");
                    if (newline < 0 && header.length() <= 64) continue;
                    if (newline < 0 || newline > 64) throw new IllegalArgumentException("Invalid citation header");
                    var indexes = header.substring(0, newline).strip();
                    if ("0".equals(indexes)) break;
                    sources = java.util.Arrays.stream(indexes.split(","))
                            .map(String::strip).map(Integer::parseInt).toList();
                    citedAnswer(new KnowledgeAi.Answer("evidence", sources), tickets);
                    text = header.substring(newline + 1);
                }
                if (text.isEmpty()) continue;
                if (answer.length() + text.length() > MAX_ANSWER_LENGTH)
                    throw new IllegalArgumentException("Answer exceeded its length limit");
                long now = System.nanoTime();
                if (nextAccessCheck == 0 || now - nextAccessCheck >= 0) {
                    identity.current(email, workspaceId);
                    nextAccessCheck = now + java.time.Duration.ofSeconds(1).toNanos();
                }
                answer.append(text);
                emit.accept(new AskStreamEvent(text, null, null));
            }
        }
        identity.current(email, workspaceId);
        emit.accept(new AskStreamEvent(null,
                citedAnswer(new KnowledgeAi.Answer(answer.toString(), sources == null ? List.of() : sources), tickets),
                null));
    }

    private List<TicketSummaryRepository.Evidence> retrievalEvidence(Long workspaceId, String question) {
        var exactLabel = labelMatch(WorkspaceLabels.queryName(question));
        return summaries.evidence(workspaceId, question, embeddings.query(question), exactLabel, MAX_EVIDENCE_TICKETS);
    }

    private static List<KnowledgeAi.Evidence> answerEvidence(List<TicketSummaryRepository.Evidence> tickets) {
        return tickets.stream()
                .map(ticket -> new KnowledgeAi.Evidence(
                        ticket.title(), ticket.capture(), ticket.details(), ticket.manualLabels()))
                .toList();
    }

    private AskView citedAnswer(
            KnowledgeAi.Answer draft, List<TicketSummaryRepository.Evidence> tickets) {
        if (draft == null || draft.sources() == null || draft.answer() == null) {
            throw new IllegalArgumentException("Missing answer data");
        }
        if (!TicketRules.meaningful(draft.answer()) || draft.sources().isEmpty()) {
            return new AskView(null, List.of());
        }
        if (draft.answer().length() > MAX_ANSWER_LENGTH
                || draft.sources().size() > tickets.size()
                || draft.sources().stream()
                        .anyMatch(index -> index == null || index < 1 || index > tickets.size())) {
            throw new IllegalArgumentException("Invalid answer data");
        }
        var sources =
                draft.sources().stream()
                        .distinct()
                        .map(index -> tickets.get(index - 1))
                        .map(ticket -> new AskView.Source(ticket.id(), ticket.title()))
                        .toList();
        return new AskView(draft.answer().strip(), sources);
    }

    @Override
    public RefinementView refine(String email, Long workspaceId, RefinementRequest request) {
        identity.current(email, workspaceId);
        if (request == null
                || !("title".equals(request.field()) || "capture".equals(request.field()))) {
            TicketRules.invalid("Choose Title or Capture for refinement.");
        }
        TicketRules.validate(request.content());
        var mode = request.mode();
        String original = RefinementRules.original(request.content(), request.field());
        try {
            var text = ai.refine(original, request.field(), mode);
            TicketRules.text(
                    text,
                    RefinementRules.maxCharacters(original, request.field(), mode),
                    "Suggested wording");
            return new RefinementView(request.field(), text);
        } catch (RuntimeException exception) {
            throw new KnowledgeException(
                    503,
                    "REFINEMENT_UNAVAILABLE",
                    "Refinement is unavailable. Your writing is safe; retry or publish as"
                            + " written.");
        }
    }
}
