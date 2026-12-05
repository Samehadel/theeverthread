package com.theeverthread.knowledge.internal.service;

import com.theeverthread.knowledge.api.dto.WorkspaceLabel;
import com.theeverthread.knowledge.internal.repository.WorkspaceLabelRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

@Component
@RequiredArgsConstructor
class WorkspaceLabels {
    private static final int MAX_LABELS = 10;
    private static final int MAX_LENGTH = 60;
    private static final Set<String> COLORS = Set.of("violet", "blue", "teal", "green", "amber", "rose");

    private final WorkspaceLabelRepository repository;

    List<WorkspaceLabel> names(Long workspaceId, boolean assigned) {
        var rows = assigned ? repository.assignedLabels(workspaceId) : repository.labels(workspaceId);
        return rows.stream().map(WorkspaceLabels::view).toList();
    }

    WorkspaceLabel register(Long workspaceId, WorkspaceLabel request) {
        String name = validate(request == null ? null : request.name());
        String color = request.color() == null ? "violet" : request.color();
        if (!COLORS.contains(color)) TicketRules.invalid("Choose a supported label color.");
        String key = key(name);
        repository.register(workspaceId, key, name, color);
        return repository.label(workspaceId, key).map(WorkspaceLabels::view).orElseThrow();
    }

    private static WorkspaceLabel view(WorkspaceLabelRepository.LabelRow row) {
        return new WorkspaceLabel(row.getName(), row.getColor());
    }

    static String filterName(String label) {
        return label == null || label.isBlank() ? null : validate(label);
    }

    static String queryName(String text) {
        String name = Normalizer.normalize(text, Normalizer.Form.NFC);
        return name.length() > MAX_LENGTH ? null : name;
    }

    static Map<String, String> normalize(List<String> labels) {
        var names = new TreeMap<String, String>();
        if (labels == null) return names;
        if (labels.size() > MAX_LABELS) TicketRules.invalid("Choose at most 10 manual labels.");
        for (var label : labels) {
            String name = validate(label);
            names.putIfAbsent(key(name), name);
        }
        return names;
    }

    static String key(String label) {
        return label.toLowerCase(Locale.ROOT);
    }

    private static String validate(String label) {
        if (label == null) TicketRules.invalid("Enter a manual label.");
        String name = Normalizer.normalize(label, Normalizer.Form.NFC).strip();
        if (!TicketRules.meaningful(name) || name.length() > MAX_LENGTH
                || name.codePoints().anyMatch(Character::isISOControl)) {
            TicketRules.invalid("Manual labels must contain 1 to 60 characters on one line.");
        }
        return name;
    }
}
