package com.theeverthread.knowledge.api.service;

import com.theeverthread.knowledge.api.dto.*;

import java.util.List;
import java.util.Map;

public interface KnowledgeService {
    Map<String, String> attributes(String email, Long workspaceId);

    List<WorkspaceLabel> manualLabels(String email, Long workspaceId, boolean assigned);

    WorkspaceLabel createWorkspaceLabel(String email, Long workspaceId, WorkspaceLabel request);

    WorkspaceLabel updateWorkspaceLabel(String email, Long workspaceId, String name, WorkspaceLabel request);

    WorkspaceLabel deleteWorkspaceLabel(String email, Long workspaceId, String name);

    CreateTicketRequest validateSubmission(CreateTicketRequest request);

    TicketView create(String email, Long workspaceId, CreateTicketRequest request);

    TicketPage browse(
            String email, Long workspaceId, String detailsType, Integer limit, String cursor);

    default TicketPage search(String email, Long workspaceId, String query, String detailsType,
            Integer limit, String cursor) {
        return search(email, workspaceId, query, detailsType, null, limit, cursor);
    }

    TicketPage search(
            String email,
            Long workspaceId,
            String query,
            String detailsType,
            String label,
            Integer limit,
            String cursor);

    void streamAsk(String email, Long workspaceId, AskRequest request,
            java.util.function.Consumer<AskStreamEvent> emit);

    AskView ask(String email, Long workspaceId, AskRequest request);

    TicketView update(String email, Long workspaceId, Long id, UpdateTicketRequest request);

    TicketView get(String email, Long workspaceId, Long id);

    RefinementView refine(String email, Long workspaceId, RefinementRequest request);
}
