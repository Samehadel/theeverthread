package com.theeverthread.knowledge.internal.service;

import com.theeverthread.knowledge.api.dto.*;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;

public interface KnowledgeAi {
    record Evidence(String title, String capture, String details, List<String> manualLabels) {
        public Evidence(String title, String capture, String details) {
            this(title, capture, details, List.of());
        }
    }

    record Answer(String answer, List<Integer> sources) {}

    default String refine(String original, String field) {
        return refine(original, field, RefinementMode.PROOFREAD);
    }

    String refine(String original, String field, RefinementMode mode);

    List<String> classify(TicketContent content, Map<String, String> definitions);

    Flux<String> stream(String question, List<Evidence> evidence);

    Answer answer(String question, List<Evidence> evidence);
}
