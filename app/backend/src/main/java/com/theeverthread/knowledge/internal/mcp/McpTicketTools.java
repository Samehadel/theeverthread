package com.theeverthread.knowledge.internal.mcp;

import com.theeverthread.identity.api.exception.IdentityException;
import com.theeverthread.identity.api.service.IdentityService;
import com.theeverthread.knowledge.api.exception.KnowledgeException;

import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.transport.DefaultServerTransportSecurityValidator;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;

import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStatelessServerTransport;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "theeverthread.mcp.enabled", havingValue = "true")
class McpTicketTools {
    private static final String ACCOUNT_ID = "everthread_account_id";
    private static final String PUBLISH_SCHEMA = """
            {
              "type":"object",
              "additionalProperties":false,
              "required":["workspaceId","submissionId","title","capture"],
              "properties":{
                "workspaceId":{"type":"string","pattern":"^[1-9][0-9]*$","description":"ID of the workspace the user chose."},
                "submissionId":{"type":"string","format":"uuid","description":"Generate a UUID once per draft. Reuse it with identical arguments when retrying or checking whether the draft was published. For edits, use a new UUID."},
                "title":{"type":"string","minLength":1,"maxLength":200},
                "capture":{"type":"string","minLength":1,"maxLength":1000},
                "details":{"type":"string","maxLength":30000,"description":"Optional plain-text details. If omitted, the review uses the capture as the Details paragraph."},
                "suggestedLabels":{"type":"array","maxItems":10,"items":{"type":"string","maxLength":60}}
              }
            }
            """;

    @Bean
    WebMvcStatelessServerTransport mcpWebTransport(
            @Qualifier("mcpServerJsonMapper") JsonMapper mapper,
            @Value("${theeverthread.registration.public-origin}") String origin) {
        return WebMvcStatelessServerTransport.builder()
                .jsonMapper(new JacksonMcpJsonMapper(mapper))
                .messageEndpoint("/api/mcp")
                .securityValidator(DefaultServerTransportSecurityValidator.builder()
                        .allowedOrigins(List.of(origin, "https://chatgpt.com")).build())
                .contextExtractor(request -> request.principal()
                        .filter(JwtAuthenticationToken.class::isInstance)
                        .map(JwtAuthenticationToken.class::cast)
                        .flatMap(token -> {
                            Object claim = token.getToken().getClaims().get(ACCOUNT_ID);
                            return claim instanceof String id
                                    ? java.util.Optional.of(McpTransportContext.create(Map.of(ACCOUNT_ID, id)))
                                    : java.util.Optional.empty();
                        })
                        .orElse(McpTransportContext.EMPTY))
                .build();
    }

    @Bean
    List<SyncToolSpecification> ticketTools(IdentityService identity, McpTicketReviews reviews,
            @Qualifier("mcpServerJsonMapper") JsonMapper json) {
        var workspaces = Tool.builder().name("list_workspaces").title("List Everthread workspaces")
                .description("List active Everthread workspaces for the signed-in user. Ask them to choose an explicit destination.")
                .inputSchema(Map.of("type", "object", "additionalProperties", false))
                .annotations(ToolAnnotations.builder().readOnlyHint(true).build())
                .build();
        var publish = Tool.builder().name("publish_knowledge_ticket").title("Review and publish a knowledge ticket")
                .description("""
                        Use when the user asks to capture knowledge from this chat in Everthread.
                        Summarize the conversation into a title, capture, optional details, and suggested labels.
                        Use list_workspaces to resolve the user's chosen destination. Send only the draft.
                        If the result is REVIEW_REQUIRED, give the user the review link and explain that
                        they must review and publish in Everthread. When asked for the published link,
                        call again with the same submission ID and identical arguments.
                        """)
                .inputSchema(new JacksonMcpJsonMapper(json), PUBLISH_SCHEMA)
                .annotations(ToolAnnotations.builder().readOnlyHint(false).destructiveHint(false)
                        .idempotentHint(true).openWorldHint(false).build())
                .build();
        return List.of(
                new SyncToolSpecification(workspaces, (context, request) -> call(json, () -> {
                    var available = identity.activeAccount(accountId(context)).workspaces().stream()
                            .map(workspace -> Map.of("id", workspace.id().toString(),
                                    "name", workspace.name(), "role", workspace.role()))
                            .toList();
                    return Map.of("workspaces", available);
                })),
                new SyncToolSpecification(publish, (context, request) -> call(json, () -> {
                    var args = json.convertValue(request.arguments(), PublishArgs.class);
                    if (args == null || args.submissionId() == null) {
                        throw new IllegalArgumentException("A submission ID is required.");
                    }
                    var result = reviews.prepare(accountId(context), positiveId(args.workspaceId()),
                            args.submissionId(), args.title(), args.capture(), args.details(), args.suggestedLabels());
                    return Map.of("status", result.status(), "workspaceName", result.workspaceName(), "url", result.url());
                })));
    }

    private static CallToolResult call(JsonMapper json, Supplier<Map<String, ?>> operation) {
        try {
            var result = operation.get();
            return CallToolResult.builder().structuredContent(result)
                    .addTextContent(json.writeValueAsString(result)).build();
        } catch (IdentityException error) {
            return failure(error.code(), error.getMessage());
        } catch (KnowledgeException error) {
            return failure(error.code(), error.getMessage());
        } catch (IllegalArgumentException | JacksonException error) {
            return failure("INVALID_ARGUMENTS", "Check the tool arguments and try again.");
        }
    }

    private static CallToolResult failure(String code, String message) {
        return CallToolResult.builder().isError(true).addTextContent(code + ". " + message).build();
    }

    private static Long accountId(McpTransportContext context) {
        try {
            return positiveId((String) context.get(ACCOUNT_ID));
        } catch (IllegalArgumentException error) {
            throw new IdentityException(403, "ACCOUNT_LINK_REQUIRED",
                    "This OAuth account is not linked to an Everthread account.");
        }
    }

    private static Long positiveId(String value) {
        long number = Long.parseLong(value);
        if (number < 1) throw new IllegalArgumentException("A positive ID is required.");
        return number;
    }

    record PublishArgs(String workspaceId, UUID submissionId, String title, String capture,
            String details, List<String> suggestedLabels) {}
}
