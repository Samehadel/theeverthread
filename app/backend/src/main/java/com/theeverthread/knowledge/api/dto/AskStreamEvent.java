package com.theeverthread.knowledge.api.dto;

public record AskStreamEvent(String text, AskView result, String error, Integer status) {
    public AskStreamEvent(String text, AskView result, String error) {
        this(text, result, error, null);
    }
}
