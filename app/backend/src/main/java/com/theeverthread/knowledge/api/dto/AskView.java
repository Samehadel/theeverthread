package com.theeverthread.knowledge.api.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.util.List;

public record AskView(String answer, List<Source> sources) {
    public record Source(@JsonFormat(shape = JsonFormat.Shape.STRING) Long id, String title) {}
}
