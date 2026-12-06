package com.theeverthread.knowledge.controller;

import com.theeverthread.knowledge.internal.mcp.McpTicketReviews;

import lombok.RequiredArgsConstructor;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.UUID;

@RestController
@RequestMapping("/api/knowledge/chat-reviews")
@ConditionalOnProperty(name = "theeverthread.mcp.enabled", havingValue = "true")
@RequiredArgsConstructor
class McpTicketReviewController {
    private final McpTicketReviews reviews;

    @GetMapping("/{id}")
    ResponseEntity<McpTicketReviews.Review> read(Principal principal, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reviews.review(principal.getName(), id));
    }

    @PostMapping("/{id}/publish")
    ResponseEntity<McpTicketReviews.Submission> publish(Principal principal, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reviews.publish(principal.getName(), id));
    }
}
