package com.theeverthread.knowledge.api.dto;

import java.util.List;

public record UpdateTicketRequest(Long version, TicketContent content, List<String> manualLabels) {
    public UpdateTicketRequest(Long version, TicketContent content) {
        this(version, content, null);
    }
}
