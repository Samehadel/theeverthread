package com.theeverthread.knowledge.api.dto;

import java.util.UUID;

import java.util.List;

public record CreateTicketRequest(UUID submissionId, TicketContent content, List<String> manualLabels) {
    public CreateTicketRequest(UUID submissionId, TicketContent content) {
        this(submissionId, content, null);
    }
}
