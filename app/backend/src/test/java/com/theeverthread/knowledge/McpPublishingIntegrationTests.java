package com.theeverthread.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.theeverthread.JpaTestDatabase;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@Testcontainers
@Import(JpaTestDatabase.class)
@SpringBootTest(properties = {
    "theeverthread.mcp.enabled=true",
    "theeverthread.mcp.issuer=https://issuer.example",
    "theeverthread.registration.public-origin=https://everthread.example",
    "theeverthread.registration.delivery.enabled=false",
    "theeverthread.knowledge.classification.enabled=false"
})
@AutoConfigureMockMvc
class McpPublishingIntegrationTests {
    private static final String MEMBER = "chat-member@example.com";
    private static final String OTHER = "chat-other@example.com";

    @Container
    static PostgreSQLContainer database = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.2-pg17-trixie").asCompatibleSubstituteFor("postgres"));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", database::getJdbcUrl);
        registry.add("spring.datasource.username", database::getUsername);
        registry.add("spring.datasource.password", database::getPassword);
    }

    @Autowired MockMvc mvc;
    @Autowired JpaTestDatabase data;
    @Autowired JsonMapper json;
    @MockitoBean(name = "mcpJwtDecoder") JwtDecoder decoder;

    private Long authorId;
    private Long workspaceId;

    @BeforeEach
    void prepareAccounts() {
        data.execute("TRUNCATE KNOWLEDGE_TICKET, ACCOUNT, WORKSPACE CASCADE");
        workspaceId = workspace("Incident response");
        authorId = member(MEMBER, workspaceId);
        member(OTHER, workspace("Private workspace"));
        token("valid", "knowledge:publish");
        token("wrong-scope", "knowledge:read");
        when(decoder.decode("expired")).thenThrow(new BadJwtException("Expired"));
    }

    @Test
    void publishesOnlyTheReviewedDraftAndReturnsItsLinkForEveryRetry() throws Exception {
        var input = draft(UUID.randomUUID(), "Verify the rollback");
        tool("list_workspaces", Map.of(), "valid")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.structuredContent.workspaces.length()").value(1))
                .andExpect(jsonPath("$.result.structuredContent.workspaces[0].id").value(workspaceId.toString()));
        String review = reviewPath(input);
        assertThat(reviewPath(input)).isEqualTo(review);
        assertThat(ticketCount()).isZero();

        mvc.perform(get(review).with(user(OTHER))).andExpect(status().isNotFound());
        mvc.perform(get(review).with(user(MEMBER))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.workspaceName").value("Incident response"))
                .andExpect(jsonPath("$.data.draft.content.title").value("Verify the rollback"))
                .andExpect(jsonPath("$.data.draft.content.details[0].text").value("Check the release metric."))
                .andExpect(jsonPath("$.data.draft.manualLabels[0]").value("Release"));
        mvc.perform(post(review + "/publish").with(user(MEMBER))).andExpect(status().isForbidden());
        mvc.perform(post(review + "/publish").with(user(OTHER)).with(csrf())).andExpect(status().isNotFound());
        assertThat(ticketCount()).isZero();

        String url;
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> confirm(review));
            var second = executor.submit(() -> confirm(review));
            url = first.get(10, TimeUnit.SECONDS);
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(url);
        }
        assertThat(ticketCount()).isEqualTo(1);
        assertThat(data.queryForObject("SELECT AUTHOR_ID FROM KNOWLEDGE_TICKET", Long.class)).isEqualTo(authorId);
        assertThat(data.queryForObject("SELECT WORKSPACE_ID FROM KNOWLEDGE_TICKET", Long.class)).isEqualTo(workspaceId);
        assertThat(url).endsWith("?workspace=" + workspaceId);
        tool("publish_knowledge_ticket", input, "valid")
                .andExpect(jsonPath("$.result.structuredContent.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.result.structuredContent.url").value(url));
        tool("publish_knowledge_ticket", draft(UUID.fromString((String) input.get("submissionId")), "Changed content"), "valid")
                .andExpect(jsonPath("$.result.isError").value(true))
                .andExpect(jsonPath("$.result.content[0].text").value(org.hamcrest.Matchers.startsWith("SUBMISSION_CONFLICT")));
        assertThat(ticketCount()).isEqualTo(1);
    }

    @Test
    void checksOAuthAndRevalidatesMembershipAtConfirmation() throws Exception {
        mvc.perform(get("/.well-known/oauth-protected-resource/api/mcp"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resource").value("https://everthread.example/api/mcp"))
                .andExpect(jsonPath("$.authorization_servers[0]").value("https://issuer.example"));
        tool("list_workspaces", Map.of(), "expired")
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate",
                        org.hamcrest.Matchers.containsString("/.well-known/oauth-protected-resource/api/mcp")));
        tool("list_workspaces", Map.of(), "wrong-scope").andExpect(status().isForbidden());

        var tooLong = draft(UUID.randomUUID(), "a".repeat(201));
        tool("publish_knowledge_ticket", tooLong, "valid")
                .andExpect(jsonPath("$.result.isError").value(true));
        String review = reviewPath(draft(UUID.randomUUID(), "Verify the rollback"));
        data.update("UPDATE WORKSPACE_MEMBERSHIP SET ACTIVE = FALSE WHERE ACCOUNT_ID = ?", authorId);
        mvc.perform(post(review + "/publish").with(user(MEMBER)).with(csrf()))
                .andExpect(status().isForbidden());
        assertThat(ticketCount()).isZero();
    }

    private Map<String, Object> draft(UUID submission, String title) {
        return Map.of("workspaceId", workspaceId.toString(), "submissionId", submission.toString(),
                "title", title, "capture", "Check the release metric.", "suggestedLabels", List.of("Release"));
    }

    private ResultActions tool(String name, Map<String, Object> arguments, String token) throws Exception {
        return mvc.perform(post("/api/mcp").header("Authorization", "Bearer " + token)
                .header("MCP-Protocol-Version", "2025-06-18")
                .contentType("application/json").accept("application/json", "text/event-stream")
                .content(json.writeValueAsString(Map.of(
                        "jsonrpc", "2.0", "id", 1, "method", "tools/call",
                        "params", Map.of("name", name, "arguments", arguments)))));
    }

    private String reviewPath(Map<String, Object> input) throws Exception {
        var result = tool("publish_knowledge_ticket", input, "valid")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.structuredContent.status").value("REVIEW_REQUIRED"))
                .andReturn();
        var url = json.readTree(result.getResponse().getContentAsString())
                .at("/result/structuredContent/url").asString();
        var path = URI.create(url).getPath();
        return "/api/knowledge/chat-reviews/" + path.substring(path.lastIndexOf('/') + 1);
    }

    private String confirm(String review) throws Exception {
        var result = mvc.perform(post(review + "/publish").with(user(MEMBER)).with(csrf()))
                .andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsString()).at("/data/url").asString();
    }

    private void token(String value, String scope) {
        when(decoder.decode(value)).thenReturn(Jwt.withTokenValue(value).header("alg", "RS256")
                .subject("mcp-account").claim("everthread_account_id", authorId.toString())
                .claim("scope", scope).build());
    }

    private Long ticketCount() {
        return data.queryForObject("SELECT COUNT(*) FROM KNOWLEDGE_TICKET", Long.class);
    }

    private Long workspace(String name) {
        return data.queryForObject("INSERT INTO WORKSPACE (NAME, STATUS) VALUES (?, 'ACTIVE') RETURNING ID",
                Long.class, name);
    }

    private Long member(String email, Long workspace) {
        Long id = data.queryForObject("""
                INSERT INTO ACCOUNT (EMAIL, FULL_NAME, PASSWORD_HASH, STATUS, DEFAULT_WORKSPACE_ID, UPDATED_AT)
                VALUES (?, 'Chat member', 'unused', 'ACTIVE', ?, CURRENT_TIMESTAMP) RETURNING ID
                """, Long.class, email, workspace);
        data.update("INSERT INTO WORKSPACE_MEMBERSHIP (ACCOUNT_ID, WORKSPACE_ID, ROLE) VALUES (?, ?, 'MEMBER')",
                id, workspace);
        return id;
    }
}
