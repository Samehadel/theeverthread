package com.theeverthread.knowledge.api.dto;

public record WorkspaceLabel(String name, String color) {
    public WorkspaceLabel(String name) {
        this(name, null);
    }
}
