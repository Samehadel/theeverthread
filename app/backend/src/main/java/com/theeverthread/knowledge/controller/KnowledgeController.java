package com.theeverthread.knowledge.controller;

import com.theeverthread.knowledge.api.dto.*;
import com.theeverthread.knowledge.api.service.KnowledgeService;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/knowledge/tickets")
@RequiredArgsConstructor
public class KnowledgeController {
    private final KnowledgeService knowledge;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TicketView create(
            Principal principal,
            @RequestHeader("X-Workspace-Id") Long workspaceId,
            @RequestBody CreateTicketRequest request) {
        return knowledge.create(principal.getName(), workspaceId, request);
    }

    @GetMapping
    public TicketPage browse(
            Principal principal,
            @RequestHeader("X-Workspace-Id") Long workspaceId,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String detailsType,
            @RequestParam(required = false) String label,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor) {
        return knowledge.search(principal.getName(), workspaceId, q, detailsType, label, limit, cursor);
    }

    @PostMapping(value = "/ask", headers = "X-Ask-Stream!=1")
    public AskView ask(
            Principal principal,
            @RequestHeader("X-Workspace-Id") Long workspaceId,
            @RequestBody AskRequest request) {
        return knowledge.ask(principal.getName(), workspaceId, request);
    }

    @PostMapping(value = "/ask", headers = "X-Ask-Stream=1", produces = "application/x-ndjson")
    public org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody streamAsk(
            Principal principal,
            @RequestHeader("X-Workspace-Id") Long workspaceId,
            @RequestBody AskRequest request,
            jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("X-Accel-Buffering", "no");
        var email = principal.getName();
        return output -> {
            var mapper = tools.jackson.databind.json.JsonMapper.shared();
            java.util.function.Consumer<AskStreamEvent> emit = event -> {
                try {
                    output.write(mapper.writeValueAsBytes(event));
                    output.write(10);
                    output.flush();
                } catch (java.io.IOException failure) {
                    throw new java.io.UncheckedIOException(failure);
                }
            };
            try {
                knowledge.streamAsk(email, workspaceId, request, emit);
            } catch (java.io.UncheckedIOException failure) {
                throw failure.getCause();
            } catch (com.theeverthread.knowledge.api.exception.KnowledgeException failure) {
                emit.accept(new AskStreamEvent(null, null, failure.getMessage(), failure.status()));
            } catch (RuntimeException failure) {
                emit.accept(new AskStreamEvent(null, null, "Workspace answers are unavailable right now. Try again."));
            }
        };
    }

    @GetMapping("/labels")
    public List<WorkspaceLabel> manualLabels(
            Principal principal,
            @RequestHeader("X-Workspace-Id") Long workspaceId,
            @RequestParam(defaultValue = "false") boolean assigned) {
        return knowledge.manualLabels(principal.getName(), workspaceId, assigned);
    }

    @PostMapping("/labels")
    public WorkspaceLabel createWorkspaceLabel(
            Principal principal,
            @RequestHeader("X-Workspace-Id") Long workspaceId,
            @RequestBody WorkspaceLabel request) {
        return knowledge.createWorkspaceLabel(principal.getName(), workspaceId, request);
    }

    @PutMapping("/labels")
    public WorkspaceLabel updateWorkspaceLabel(
            Principal principal,
            @RequestHeader("X-Workspace-Id") Long workspaceId,
            @RequestParam String name,
            @RequestBody WorkspaceLabel request) {
        return knowledge.updateWorkspaceLabel(principal.getName(), workspaceId, name, request);
    }

    @DeleteMapping("/labels")
    public WorkspaceLabel deleteWorkspaceLabel(
            Principal principal,
            @RequestHeader("X-Workspace-Id") Long workspaceId,
            @RequestParam String name) {
        return knowledge.deleteWorkspaceLabel(principal.getName(), workspaceId, name);
    }

    @GetMapping("/attributes")
    public Map<String, String> attributes(
            Principal principal, @RequestHeader("X-Workspace-Id") Long workspaceId) {
        return knowledge.attributes(principal.getName(), workspaceId);
    }

    @PutMapping("/{id}")
    public TicketView update(
            Principal principal,
            @RequestHeader("X-Workspace-Id") Long workspaceId,
            @PathVariable Long id,
            @RequestBody UpdateTicketRequest request) {
        return knowledge.update(principal.getName(), workspaceId, id, request);
    }

    @GetMapping("/{id}")
    public TicketView get(
            Principal principal,
            @RequestHeader("X-Workspace-Id") Long workspaceId,
            @PathVariable Long id) {
        return knowledge.get(principal.getName(), workspaceId, id);
    }

    @PostMapping("/refine")
    public RefinementView refine(
            Principal principal,
            @RequestHeader("X-Workspace-Id") Long workspaceId,
            @RequestBody RefinementRequest request) {
        return knowledge.refine(principal.getName(), workspaceId, request);
    }
}
