package com.theeverthread.knowledge;

import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.theeverthread.JpaTestDatabase;
import com.theeverthread.knowledge.api.dto.*;
import com.theeverthread.knowledge.api.exception.KnowledgeException;
import com.theeverthread.knowledge.api.service.KnowledgeService;
import com.theeverthread.knowledge.internal.repository.PassageEmbeddingRepository;
import com.theeverthread.knowledge.internal.service.*;

import org.junit.jupiter.api.*;
import org.springframework.context.annotation.Import;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;

import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

@Testcontainers
@Import(JpaTestDatabase.class)
@SpringBootTest(
        properties = {
            "management.health.mail.enabled=false",
            "theeverthread.registration.delivery.enabled=false",
            "theeverthread.knowledge.classification.enabled=false"
        })
@AutoConfigureMockMvc
class KnowledgeIntegrationTests {
    @Container
    static PostgreSQLContainer database = new PostgreSQLContainer(org.testcontainers.utility.DockerImageName
            .parse("pgvector/pgvector:0.8.2-pg17-trixie").asCompatibleSubstituteFor("postgres"));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", database::getJdbcUrl);
        registry.add("spring.datasource.username", database::getUsername);
        registry.add("spring.datasource.password", database::getPassword);
    }

    @Autowired KnowledgeService knowledge;
    @Autowired ClassificationWorker worker;
    @Autowired ClassificationTransactions transactions;
    @Autowired JpaTestDatabase databaseQueries;
    @Autowired AttributeCatalog catalog;
    @Autowired PassageEmbeddingRepository passages;
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @MockitoBean
    KnowledgeAi ai;

    @MockitoSpyBean
    Clock clock;
    Long workspace;
    Long author;

    @MockitoSpyBean KnowledgeEmbeddings embeddings;

    @Test
    void manualLabelsAreWorkspaceScopedAndParticipateInSearchAndAsk() throws Exception {
        var creator = "member@example.com";
        var teammate = "admin@example.com";
        var label = "Mercury protocol";
        var request = new CreateTicketRequest(UUID.randomUUID(), content(), List.of(" " + label + " "));
        var ticket = knowledge.create(creator, workspace, request);
        var second = knowledge.create(teammate, workspace,
                new CreateTicketRequest(UUID.randomUUID(), editedContent("A second note"),
                        List.of("MERCURY PROTOCOL", "ON")));
        var outsider = "outsider@example.com";
        var otherWorkspace = workspaceFor(outsider);
        knowledge.create(outsider, otherWorkspace,
                new CreateTicketRequest(UUID.randomUUID(), content(), List.of("Private label")));

        assertThat(second.manualLabels()).containsExactly("MERCURY PROTOCOL", "ON");
        assertThat(databaseQueries.queryForObject("SELECT count(*) FROM KNOWLEDGE_WORKSPACE_LABEL", Long.class))
                .isZero();
        assertThat(knowledge.manualLabels(outsider, otherWorkspace, false)).isEmpty();
        assertThat(knowledge.manualLabels(outsider, otherWorkspace, true)).containsExactly(new WorkspaceLabel("Private label"));
        mvc.perform(get("/api/knowledge/tickets/labels").with(user(teammate))
                        .header("X-Workspace-Id", workspace))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
        mvc.perform(get("/api/knowledge/tickets/labels").with(user(teammate))
                        .header("X-Workspace-Id", workspace).param("assigned", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[1].name").value("ON"));

        databaseQueries.update("""
                INSERT INTO KNOWLEDGE_WORKSPACE_LABEL (WORKSPACE_ID, LABEL_KEY, NAME)
                VALUES (?, 'release notes', 'release notes')
                """, workspace);
        assertThat(knowledge.manualLabels(teammate, workspace, false)).isEmpty();
        mvc.perform(post("/api/knowledge/tickets/labels").with(user(creator)).with(csrf())
                        .header("X-Workspace-Id", workspace)
                        .contentType("application/json")
                        .content(json.writeValueAsString(new WorkspaceLabel("Release notes", "teal"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Release notes"))
                .andExpect(jsonPath("$.data.color").value("teal"));
        assertThat(knowledge.createWorkspaceLabel(teammate, workspace, new WorkspaceLabel("RELEASE NOTES", "rose")))
                .isEqualTo(new WorkspaceLabel("Release notes", "teal"));
        assertThat(knowledge.manualLabels(creator, workspace, false)).containsExactly(new WorkspaceLabel("Release notes", "teal"));
        assertThat(knowledge.manualLabels(outsider, otherWorkspace, false)).isEmpty();
        mvc.perform(post("/api/knowledge/tickets/labels").with(user(outsider)).with(csrf())
                        .header("X-Workspace-Id", workspace)
                        .contentType("application/json")
                        .content(json.writeValueAsString(new WorkspaceLabel("Outside label"))))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/knowledge/tickets").with(user(teammate))
                        .header("X-Workspace-Id", workspace)
                        .param("q", "Mercury idempotency").param("label", "mercury protocol"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(ticket.id().toString()))
                .andExpect(jsonPath("$.data.items[0].manualLabels[0]").value(label));

        assertThat(knowledge.search(teammate, workspace, "on", null, 20, null).items())
                .extracting(TicketSummary::id).containsExactly(second.id());
        assertThat(knowledge.search(outsider, otherWorkspace, label, null, 20, null).items()).isEmpty();
        var firstPage = knowledge.search(teammate, workspace, null, null, label, 1, null);
        assertThat(firstPage.nextCursor()).isNotNull();
        assertThat(knowledge.search(teammate, workspace, null, null, label, 1, firstPage.nextCursor()).items())
                .hasSize(1).doesNotContainAnyElementsOf(firstPage.items());
        assertThatThrownBy(() -> knowledge.search(teammate, workspace, null, null, "ON", 1, firstPage.nextCursor()))
                .isInstanceOf(KnowledgeException.class);

        String question = "How does Mercury protocol work?";
        when(ai.answer(eq(question), anyList()))
                .thenReturn(new KnowledgeAi.Answer("Reuse the same key.", List.of(1)));
        when(ai.stream(eq(question), anyList()))
                .thenReturn(reactor.core.publisher.Flux.just("1\n", "Reuse the same key."));
        assertThat(knowledge.ask(teammate, workspace, new AskRequest(question)).sources()).hasSize(1);
        var stream = new ArrayList<AskStreamEvent>();
        knowledge.streamAsk(teammate, workspace, new AskRequest(question), stream::add);
        assertThat(stream.getLast().result().sources()).hasSize(1);
        verify(ai).answer(eq(question), argThat(evidence -> evidence.size() == 2
                && evidence.stream().allMatch(row -> row.manualLabels().stream().anyMatch(label::equalsIgnoreCase))));
        verify(ai).stream(eq(question), argThat(evidence -> evidence.size() == 2
                && evidence.stream().allMatch(row -> row.manualLabels().stream().anyMatch(label::equalsIgnoreCase))));

        assertThatThrownBy(() -> knowledge.update(teammate, workspace, ticket.id(),
                new UpdateTicketRequest(ticket.version(), ticket.content(), List.of())))
                .isInstanceOf(KnowledgeException.class);
        var changed = knowledge.update(creator, workspace, ticket.id(),
                new UpdateTicketRequest(ticket.version(), ticket.content(), List.of("Escalation", "RELEASE NOTES")));
        assertThat(changed.manualLabels()).containsExactly("Escalation", "RELEASE NOTES");
        assertThat(knowledge.manualLabels(teammate, workspace, false)).containsExactly(new WorkspaceLabel("Release notes", "teal"));
        assertThat(knowledge.manualLabels(teammate, workspace, true))
                .contains(new WorkspaceLabel("Escalation"), new WorkspaceLabel("RELEASE NOTES", "teal"));
        assertThat(changed.version()).isEqualTo(ticket.version() + 1);
        assertThat(knowledge.create(creator, workspace, request).manualLabels()).containsExactly("Escalation", "RELEASE NOTES");
        assertThatThrownBy(() -> knowledge.create(creator, workspace,
                new CreateTicketRequest(request.submissionId(), content(), List.of("Escalation"))))
                .isInstanceOf(KnowledgeException.class);
        assertThat(knowledge.search(teammate, workspace, "Mercury idempotency", null, 20, null).items()).isEmpty();
    }

    @Test
    void editingWorkspaceLabelsUpdatesTicketsAndDeletingKeepsTheirAssignments() throws Exception {
        var creator = "member@example.com";
        var teammate = "admin@example.com";
        var outsider = "outsider@example.com";
        var otherWorkspace = workspaceFor(outsider);
        var original = "Handoff / on-call";
        var replacement = "Release readiness";
        knowledge.createWorkspaceLabel(creator, workspace, new WorkspaceLabel(original, "blue"));
        knowledge.createWorkspaceLabel(creator, workspace, new WorkspaceLabel("Already used", "green"));
        var ticket = knowledge.create(creator, workspace, new CreateTicketRequest(UUID.randomUUID(), content(),
                List.of(original, replacement, "Ticket only")));
        var other = knowledge.create(outsider, otherWorkspace,
                new CreateTicketRequest(UUID.randomUUID(), content(), List.of(original)));

        mvc.perform(put("/api/knowledge/tickets/labels").with(user(teammate)).with(csrf())
                        .header("X-Workspace-Id", workspace).param("name", original)
                        .contentType("application/json")
                        .content(json.writeValueAsString(new WorkspaceLabel("Already used", "teal"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("WORKSPACE_LABEL_NAME_TAKEN"));
        assertThat(knowledge.get(creator, workspace, ticket.id()).version()).isEqualTo(ticket.version());

        mvc.perform(put("/api/knowledge/tickets/labels").with(user(teammate)).with(csrf())
                        .header("X-Workspace-Id", workspace).param("name", original)
                        .contentType("application/json")
                        .content(json.writeValueAsString(new WorkspaceLabel(original, "purple"))))
                .andExpect(status().isBadRequest());

        mvc.perform(put("/api/knowledge/tickets/labels").with(user(teammate)).with(csrf())
                        .header("X-Workspace-Id", workspace).param("name", original)
                        .contentType("application/json")
                        .content(json.writeValueAsString(new WorkspaceLabel(original, "teal"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.color").value("teal"));
        assertThat(knowledge.get(creator, workspace, ticket.id()).version()).isEqualTo(ticket.version());

        mvc.perform(put("/api/knowledge/tickets/labels").with(user(teammate)).with(csrf())
                        .header("X-Workspace-Id", workspace).param("name", original)
                        .contentType("application/json")
                        .content(json.writeValueAsString(new WorkspaceLabel(replacement, "rose"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.name").value(replacement));
        var renamed = knowledge.get(creator, workspace, ticket.id());
        assertThat(renamed.manualLabels()).containsExactly(replacement, "Ticket only");
        assertThat(renamed.version()).isEqualTo(ticket.version() + 1);
        assertThat(knowledge.get(outsider, otherWorkspace, other.id()).manualLabels()).containsExactly(original);
        assertThat(knowledge.manualLabels(teammate, workspace, false))
                .containsExactly(new WorkspaceLabel("Already used", "green"), new WorkspaceLabel(replacement, "rose"));
        assertThat(knowledge.search(creator, workspace, original, null, 20, null).items()).isEmpty();

        mvc.perform(delete("/api/knowledge/tickets/labels").with(user(outsider)).with(csrf())
                        .header("X-Workspace-Id", workspace).param("name", replacement))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/knowledge/tickets/labels").with(user(teammate)).with(csrf())
                        .header("X-Workspace-Id", workspace).param("name", replacement))
                .andExpect(status().isOk());

        assertThat(knowledge.manualLabels(creator, workspace, false))
                .containsExactly(new WorkspaceLabel("Already used", "green"));
        assertThat(knowledge.manualLabels(creator, workspace, true))
                .containsExactly(new WorkspaceLabel(replacement), new WorkspaceLabel("Ticket only"));
        assertThat(knowledge.get(creator, workspace, ticket.id()).manualLabels()).containsExactlyElementsOf(renamed.manualLabels());
        assertThat(knowledge.search(creator, workspace, replacement, null, 20, null).items())
                .extracting(TicketSummary::id).containsExactly(ticket.id());
    }

    @Test
    void manualLabelsSurviveAutomaticClassificationAndLegacyContentEdits() {
        var creator = "member@example.com";
        var label = "Release handoff";
        var ticket = knowledge.create(creator, workspace,
                new CreateTicketRequest(UUID.randomUUID(), content(), List.of(label)));
        var edited = knowledge.update(creator, workspace, ticket.id(),
                new UpdateTicketRequest(ticket.version(), editedContent("Updated capture")));
        when(ai.classify(eq(edited.content()), anyMap())).thenReturn(List.of("area:backend"));
        databaseQueries.update("""
                UPDATE KNOWLEDGE_TICKET SET NEXT_ATTEMPT_AT = CURRENT_TIMESTAMP - INTERVAL '1 second'
                WHERE ID = ?
                """, ticket.id());
        worker.runOnce();
        var classified = knowledge.get(creator, workspace, ticket.id());
        assertThat(classified.attributes()).containsExactly("area:backend");
        assertThat(classified.manualLabels()).containsExactly(label);

        var cleared = knowledge.update(creator, workspace, ticket.id(),
                new UpdateTicketRequest(classified.version(), classified.content(), List.of()));
        assertThat(cleared.manualLabels()).isEmpty();
        assertThat(cleared.attributes()).containsExactly("area:backend");
        assertThat(cleared.classificationStatus()).isEqualTo("COMPLETE");
        assertThat(knowledge.search(creator, workspace, null, null, label, 20, null).items()).isEmpty();
        assertThat(knowledge.manualLabels(creator, workspace, true)).isEmpty();
    }

    @Test
    void semanticSearchAndStreamRetrieveParaphrasesFromTheActiveWorkspace() throws Exception {
        var local = discoveryTicket("admin@example.com", workspace, "Terminate the listening process",
                "Knowledge", "Identify the socket owner and stop the process.");
        var other = discoveryTicket("outsider@example.com", workspaceFor("outsider@example.com"),
                "Unrelated private note", "Knowledge", "Private material.");
        var vector = "[1" + ",0".repeat(511) + "]";
        var model = "text-embedding-3-small";
        var pending = passages.pending(0, model);
        assertThat(pending).extracting(PassageEmbeddingRepository.Ticket::id)
                .containsExactly(local.id(), other.id());
        for (var ticket : List.of(local, other)) {
            var pendingTicket = pending.stream().filter(row -> row.id() == ticket.id()).findFirst().orElseThrow();
            var text = ticket.content().details().getFirst().text();
            passages.store(pendingTicket, model, List.of(text), List.of(vector));
            assertThat(passages.cached(ticket.id(), model)).containsExactlyEntriesOf(Map.of(text, vector));
        }
        assertThat(passages.pending(0, model)).isEmpty();

        var stale = new PassageEmbeddingRepository.Ticket(local.id(), -1, "", "[]");
        passages.store(stale, model, List.of("Stale content"), List.of(vector));
        assertThat(passages.cached(local.id(), model))
                .containsOnlyKeys(local.content().details().getFirst().text());
        var question = "How do I free up 8080?";
        doReturn(vector).when(embeddings).query(question);
        assertThat(knowledge.search("member@example.com", workspace, question, null, 20, null).items())
                .extracting(TicketSummary::id).containsExactly(local.id());
        when(ai.stream(eq(question), anyList())).thenReturn(reactor.core.publisher.Flux.just(
                "1", "\nStop the process.\n", "```java\nString value = \"example\";\n```"));

        var stream = mvc.perform(post("/api/knowledge/tickets/ask").with(user("member@example.com")).with(csrf())
                        .header("X-Workspace-Id", workspace).header("X-Ask-Stream", "1")
                        .contentType("application/json").accept("application/x-ndjson")
                        .content(json.writeValueAsString(new AskRequest(question))))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.request().asyncStarted()).andReturn();
        mvc.perform(asyncDispatch(stream)).andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(containsString("Stop the process")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(containsString("String value")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(containsString("Terminate the listening process")));
        verify(ai).stream(question, List.of(new KnowledgeAi.Evidence(
                local.content().title(), null, local.content().details().getFirst().text())));
    }

    @BeforeEach
    void setup() {
        databaseQueries.execute("TRUNCATE KNOWLEDGE_TICKET, ACCOUNT, WORKSPACE CASCADE");
        workspace = createWorkspace();
        author = seed("member@example.com", "MEMBER", workspace);
        seed("admin@example.com", "ADMIN", workspace);
        seed("outsider@example.com", "MEMBER", createWorkspace());
    }

    Long createWorkspace() {
        return databaseQueries.queryForObject(
                "INSERT INTO WORKSPACE (NAME, STATUS) VALUES ('Shared workspace', 'ACTIVE')"
                        + " RETURNING ID",
                Long.class);
    }

    Long seed(String email, String role, Long workspaceId) {
        var id =
                databaseQueries.queryForObject(
                        "INSERT INTO ACCOUNT (EMAIL, FULL_NAME, PASSWORD_HASH, STATUS,"
                                + " DEFAULT_WORKSPACE_ID, UPDATED_AT) VALUES (?, 'Ada', 'unused',"
                                + " 'ACTIVE', ?, CURRENT_TIMESTAMP) RETURNING ID",
                        Long.class,
                        email,
                        workspaceId);
        databaseQueries.update(
                "INSERT INTO WORKSPACE_MEMBERSHIP (ACCOUNT_ID, WORKSPACE_ID, ROLE) VALUES (?, ?,"
                        + " ?)",
                id,
                workspaceId,
                "ADMIN".equals(role) ? "OWNER" : "MEMBER");
        return id;
    }

    TicketContent content() {
        return new TicketContent(
                "Retry safely",
                "Reuse the same idempotency key.",
                "Coding",
                List.of(
                        new TicketContent.DetailBlock("heading", "Avoid duplicates", null, null),
                        new TicketContent.DetailBlock("code", "return key;", "java", null)));
    }

    CreateTicketRequest request() {
        return new CreateTicketRequest(UUID.randomUUID(), content());
    }

    TicketContent editedContent(String title) {
        return new TicketContent(
                title,
                "Updated capture",
                "Knowledge",
                List.of(new TicketContent.DetailBlock("paragraph", "Updated details", null, null)));
    }

    @Test
    void searchRanksFullTitleMatchesAndPagesOnlyWithinTheSelectedWorkspace() throws Exception {
        doReturn(Instant.parse("2026-11-26T12:00:00Z")).when(clock).instant();
        var otherWorkspace = workspaceFor("outsider@example.com");
        databaseQueries.update(
                "INSERT INTO WORKSPACE_MEMBERSHIP (ACCOUNT_ID, WORKSPACE_ID, ROLE) VALUES (?, ?,"
                    + " 'MEMBER')",
                author,
                otherWorkspace);
        var titleMatch =
                discoveryTicket(
                        "admin@example.com",
                        workspace,
                        "Kill a busy port",
                        "Problem",
                        "Document local cleanup.");
        var detailsMatch =
                discoveryTicket(
                        "member@example.com",
                        workspace,
                        "Stop the local server",
                        "Knowledge",
                        "To kill a process holding the port, first identify its PID.");
        var newest =
                discoveryTicket(
                        "member@example.com",
                        workspace,
                        "Restart local development",
                        "Knowledge",
                        "To kill a process holding the port, first identify its PID.");
        var other =
                discoveryTicket(
                        "outsider@example.com",
                        otherWorkspace,
                        "Kill a busy port",
                        "Problem",
                        "Private other workspace evidence.");
        discoveryTicket(
                "member@example.com", workspace, "Forward a port", "Knowledge", "Set a route.");

        mvc.perform(
                        get("/api/knowledge/tickets")
                                .with(user("member@example.com"))
                                .header("X-Workspace-Id", workspace)
                                .param("q", "how to kill port"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(3))
                .andExpect(jsonPath("$.data.items[0].id").value(titleMatch.id().toString()))
                .andExpect(jsonPath("$.data.items[1].id").value(newest.id().toString()))
                .andExpect(
                        jsonPath("$.data.items[1].matchPreview")
                                .value(containsString("kill a process holding the port")));

        var first = knowledge.search("member@example.com", workspace, "kill port", null, 1, null);
        assertThat(first.items()).extracting(TicketSummary::id).containsExactly(titleMatch.id());
        var rest =
                knowledge.search(
                        "member@example.com", workspace, "kill port", null, 2, first.nextCursor());
        assertThat(rest.items())
                .extracting(TicketSummary::id)
                .containsExactly(newest.id(), detailsMatch.id());
        assertThat(rest.nextCursor()).isNull();
        assertThat(
                        knowledge
                                .search(
                                        "member@example.com",
                                        workspace,
                                        "kill port",
                                        "Knowledge",
                                        20,
                                        null)
                                .items())
                .extracting(TicketSummary::id)
                .containsExactly(newest.id(), detailsMatch.id());
        assertThat(
                        knowledge
                                .search(
                                        "member@example.com",
                                        otherWorkspace,
                                        "kill port",
                                        null,
                                        20,
                                        null)
                                .items())
                .extracting(TicketSummary::id)
                .containsExactly(other.id());
        assertThatThrownBy(
                        () ->
                                knowledge.search(
                                        "member@example.com",
                                        otherWorkspace,
                                        "kill port",
                                        null,
                                        1,
                                        first.nextCursor()))
                .hasMessageContaining("Invalid pagination cursor");
        assertThatThrownBy(
                        () ->
                                knowledge.search(
                                        "member@example.com",
                                        workspace,
                                        "restart",
                                        null,
                                        1,
                                        first.nextCursor()))
                .hasMessageContaining("Invalid pagination cursor");
        assertThatThrownBy(
                        () ->
                                knowledge.search(
                                        "member@example.com",
                                        workspace,
                                        "kill port",
                                        "Problem",
                                        1,
                                        first.nextCursor()))
                .hasMessageContaining("Invalid pagination cursor");
        assertThat(knowledge.search("member@example.com", workspace, "?!", null, 1, null).items())
                .isEmpty();

        mvc.perform(
                        get("/api/knowledge/tickets")
                                .with(user("outsider@example.com"))
                                .header("X-Workspace-Id", workspace)
                                .param("q", "kill port"))
                .andExpect(status().isForbidden());
        mvc.perform(
                        get("/api/knowledge/tickets")
                                .with(user("member@example.com"))
                                .header("X-Workspace-Id", workspace)
                                .param("q", "x".repeat(201)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_SEARCH_QUERY"));

        knowledge.update(
                "member@example.com",
                workspace,
                detailsMatch.id(),
                new UpdateTicketRequest(
                        detailsMatch.version(), editedContent("Resolution recorded")));
        assertThat(
                        knowledge
                                .search(
                                        "member@example.com",
                                        workspace,
                                        "kill port",
                                        null,
                                        20,
                                        null)
                                .items())
                .extracting(TicketSummary::id)
                .containsExactly(titleMatch.id(), newest.id());
    }

    @Test
    void askSendsOnlyLocalWorkspaceEvidenceAndResolvesItsCitationsToTickets() throws Exception {
        var local =
                discoveryTicket(
                        "admin@example.com",
                        workspace,
                        "Free a port",
                        "Knowledge",
                        "Find the process ID and stop the development server.");
        discoveryTicket(
                "outsider@example.com",
                workspaceFor("outsider@example.com"),
                "Free a port",
                "Knowledge",
                "Private other workspace evidence.");
        var question = "How did we free the port for this application?";
        when(ai.answer(eq(question), anyList()))
                .thenReturn(
                        new KnowledgeAi.Answer(
                                "Find the process ID and stop the development server.",
                                List.of(1)));

        mvc.perform(
                        post("/api/knowledge/tickets/ask")
                                .with(user("member@example.com"))
                                .with(csrf())
                                .header("X-Workspace-Id", workspace)
                                .contentType("application/json")
                                .content(json.writeValueAsString(new AskRequest(question))))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.data.answer")
                                .value("Find the process ID and stop the development server."))
                .andExpect(jsonPath("$.data.sources.length()").value(1))
                .andExpect(jsonPath("$.data.sources[0].id").value(local.id().toString()))
                .andExpect(jsonPath("$.data.sources[0].title").value("Free a port"));
        verify(ai)
                .answer(
                        question,
                        List.of(
                                new KnowledgeAi.Evidence(
                                        local.content().title(),
                                        null,
                                        "Find the process ID and stop the development server.")));

        mvc.perform(
                        post("/api/knowledge/tickets/ask")
                                .with(user("outsider@example.com"))
                                .with(csrf())
                                .header("X-Workspace-Id", workspace)
                                .contentType("application/json")
                                .content(json.writeValueAsString(new AskRequest(question))))
                .andExpect(status().isForbidden());
        mvc.perform(
                        post("/api/knowledge/tickets/ask")
                                .with(user("member@example.com"))
                                .header("X-Workspace-Id", workspace)
                                .contentType("application/json")
                                .content(json.writeValueAsString(new AskRequest(question))))
                .andExpect(status().isForbidden());
        verifyNoMoreInteractions(ai);
    }

    @Test
    void askDoesNotReturnUncitedAnswersAndRejectsUnknownSources() {
        var irrelevant = new AskRequest("How do we grow tomatoes?");
        assertThat(knowledge.ask("member@example.com", workspace, irrelevant))
                .isEqualTo(new AskView(null, List.of()));
        verifyNoInteractions(ai);

        discoveryTicket(
                "admin@example.com",
                workspace,
                "Plant tomatoes",
                "Knowledge",
                "Add a support stake.");
        when(ai.answer(eq(irrelevant.question()), anyList()))
                .thenReturn(
                        new KnowledgeAi.Answer("Unverified text", List.of()),
                        new KnowledgeAi.Answer("Out of range", List.of(2)));
        assertThat(knowledge.ask("member@example.com", workspace, irrelevant))
                .isEqualTo(new AskView(null, List.of()));
        assertThatThrownBy(() -> knowledge.ask("member@example.com", workspace, irrelevant))
                .hasMessageContaining("Workspace answers are unavailable");
    }

    @Test
    void askRevalidatesMembershipAfterTheModelReturns() throws Exception {
        discoveryTicket(
                "admin@example.com",
                workspace,
                "Release procedure",
                "Knowledge",
                "Use the release job.");
        when(ai.answer(eq("What is the release procedure?"), anyList()))
                .thenAnswer(
                        call -> {
                            databaseQueries.update(
                                    "DELETE FROM WORKSPACE_MEMBERSHIP WHERE ACCOUNT_ID = ? AND"
                                        + " WORKSPACE_ID = ?",
                                    author,
                                    workspace);
                            return new KnowledgeAi.Answer("Use the release job.", List.of(1));
                        });

        mvc.perform(
                        post("/api/knowledge/tickets/ask")
                                .with(user("member@example.com"))
                                .with(csrf())
                                .header("X-Workspace-Id", workspace)
                                .contentType("application/json")
                                .content(
                                        json.writeValueAsString(
                                                new AskRequest("What is the release procedure?"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("WORKSPACE_ACCESS_DENIED"));
    }

    private TicketView discoveryTicket(
            String email, Long workspaceId, String title, String type, String details) {
        return knowledge.create(
                email,
                workspaceId,
                new CreateTicketRequest(
                        UUID.randomUUID(),
                        new TicketContent(
                                title,
                                null,
                                type,
                                List.of(
                                        new TicketContent.DetailBlock(
                                                "paragraph", details, null, null)))));
    }

    @Test
    void creatorEditsThroughHttpAndPublicationRetriesKeepTheirOriginalMeaning() throws Exception {
        // Exercise clocks finer than PostgreSQL's microsecond timestamp precision on every OS.
        doReturn(Instant.parse("2026-11-17T12:00:00.123456789Z")).when(clock).instant();
        var original = request();
        var created = knowledge.create("member@example.com", workspace, original);
        // Compare durable timestamps so database precision does not look like an edit.
        var published = knowledge.get("member@example.com", workspace, created.id());
        mvc.perform(
                        put("/api/knowledge/tickets/" + created.id())
                                .with(user("member@example.com"))
                                .with(csrf())
                                .header("X-Workspace-Id", workspace)
                                .contentType("application/json")
                                .content(
                                        json.writeValueAsString(
                                                new UpdateTicketRequest(
                                                        0L, editedContent("Updated title")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.content.title").value("Updated title"));
        var saved = knowledge.get("member@example.com", workspace, created.id());
        assertThat(saved.authorId()).isEqualTo(created.authorId());
        assertThat(saved.createdAt()).isEqualTo(published.createdAt());
        assertThat(saved.content()).isEqualTo(editedContent("Updated title"));
        assertThat(knowledge.create("member@example.com", workspace, original)).isEqualTo(saved);
        assertThatThrownBy(
                        () ->
                                knowledge.create(
                                        "member@example.com",
                                        workspace,
                                        new CreateTicketRequest(
                                                original.submissionId(), saved.content())))
                .isInstanceOfSatisfying(
                        KnowledgeException.class, e -> assertThat(e.status()).isEqualTo(409));
        assertThat(knowledge.browse("admin@example.com", workspace, "Knowledge", 20, null).items())
                .singleElement()
                .satisfies(row -> assertThat(row.title()).isEqualTo("Updated title"));
    }

    @Test
    void editEnforcesCreatorWorkspaceMembershipCsrfAndAuthentication() throws Exception {
        var created = knowledge.create("member@example.com", workspace, request());
        var update = new UpdateTicketRequest(0L, editedContent("Unauthorized edit"));
        var path = "/api/knowledge/tickets/" + created.id();
        mvc.perform(
                        put(path)
                                .with(user("admin@example.com"))
                                .with(csrf())
                                .header("X-Workspace-Id", workspace)
                                .contentType("application/json")
                                .content(json.writeValueAsString(update)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("TICKET_EDIT_FORBIDDEN"));
        mvc.perform(
                        put(path)
                                .with(user("outsider@example.com"))
                                .with(csrf())
                                .header("X-Workspace-Id", workspaceFor("outsider@example.com"))
                                .contentType("application/json")
                                .content(json.writeValueAsString(update)))
                .andExpect(status().isNotFound());
        mvc.perform(
                        put(path)
                                .with(user("member@example.com"))
                                .header("X-Workspace-Id", workspace)
                                .contentType("application/json")
                                .content(json.writeValueAsString(update)))
                .andExpect(status().isForbidden());
        mvc.perform(
                        put(path)
                                .with(csrf())
                                .header("X-Workspace-Id", workspace)
                                .contentType("application/json")
                                .content(json.writeValueAsString(update)))
                .andExpect(status().isUnauthorized());
        databaseQueries.update("DELETE FROM WORKSPACE_MEMBERSHIP WHERE ACCOUNT_ID=?", author);
        assertThatThrownBy(
                        () ->
                                knowledge.update(
                                        "member@example.com", workspace, created.id(), update))
                .hasMessageContaining("access to this workspace");
        assertThat(
                        databaseQueries.queryForObject(
                                "SELECT VERSION FROM KNOWLEDGE_TICKET WHERE ID=?",
                                Long.class,
                                created.id()))
                .isZero();
    }

    @Test
    void editRejectsInvalidContentAndStaleVersionsWithoutLosingSavedContent() {
        var created = knowledge.create("member@example.com", workspace, request());
        assertThatThrownBy(
                        () ->
                                knowledge.update(
                                        "member@example.com",
                                        workspace,
                                        created.id(),
                                        new UpdateTicketRequest(null, editedContent("Updated"))))
                .isInstanceOf(KnowledgeException.class);
        assertThatThrownBy(
                        () ->
                                knowledge.update(
                                        "member@example.com",
                                        workspace,
                                        created.id(),
                                        new UpdateTicketRequest(0L, editedContent(""))))
                .isInstanceOf(KnowledgeException.class);
        var saved =
                knowledge.update(
                        "member@example.com",
                        workspace,
                        created.id(),
                        new UpdateTicketRequest(0L, editedContent("First edit")));
        assertThatThrownBy(
                        () ->
                                knowledge.update(
                                        "member@example.com",
                                        workspace,
                                        created.id(),
                                        new UpdateTicketRequest(0L, editedContent("Stale edit"))))
                .isInstanceOfSatisfying(
                        KnowledgeException.class,
                        e -> {
                            assertThat(e.status()).isEqualTo(409);
                            assertThat(e.code()).isEqualTo("TICKET_EDIT_CONFLICT");
                        });
        assertThat(
                        knowledge.update(
                                "member@example.com",
                                workspace,
                                created.id(),
                                new UpdateTicketRequest(0L, saved.content())))
                .isEqualTo(saved);
        assertThat(knowledge.get("member@example.com", workspace, created.id())).isEqualTo(saved);
    }

    @Test
    void editsFenceInFlightClassificationAndQueueFreshContent() {
        var created = knowledge.create("member@example.com", workspace, request());
        databaseQueries.update(
                "UPDATE KNOWLEDGE_TICKET SET NEXT_ATTEMPT_AT=CURRENT_TIMESTAMP-INTERVAL '1"
                        + " second'");
        var oldWork = transactions.claim();
        var saved =
                knowledge.update(
                        "member@example.com",
                        workspace,
                        created.id(),
                        new UpdateTicketRequest(0L, editedContent("Reclassified edit")));
        transactions.complete(oldWork, List.of("area:backend"), catalog.definitions());
        transactions.fail(oldWork);
        var pending = knowledge.get("member@example.com", workspace, created.id());
        assertThat(pending.version()).isEqualTo(1);
        assertThat(pending.classificationStatus()).isEqualTo("PENDING");
        assertThat(pending.attributes()).isEmpty();
        databaseQueries.update(
                "UPDATE KNOWLEDGE_TICKET SET NEXT_ATTEMPT_AT=CURRENT_TIMESTAMP-INTERVAL '1"
                        + " second'");
        var newWork = transactions.claim();
        assertThat(newWork.content()).isEqualTo(saved.content());
        transactions.complete(newWork, List.of("area:backend"), catalog.definitions());
        var classified = knowledge.get("member@example.com", workspace, created.id());
        assertThat(classified.classificationStatus()).isEqualTo("COMPLETE");
        assertThat(classified.attributes()).containsExactly("area:backend");
        assertThat(classified.version()).isEqualTo(1);
        // Retrying an acknowledged or uncertain save must preserve successful classification.
        assertThat(
                        knowledge.update(
                                "member@example.com",
                                workspace,
                                created.id(),
                                new UpdateTicketRequest(0L, saved.content())))
                .isEqualTo(classified);
    }

    @Test
    void simultaneousEditsFromOneVersionAcceptExactlyOneWriter() throws Exception {
        var created = knowledge.create("member@example.com", workspace, request());
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var futures = new ArrayList<Future<Integer>>();
            for (var title : List.of("First tab", "Second tab")) {
                futures.add(
                        executor.submit(
                                () -> {
                                    start.await();
                                    try {
                                        knowledge.update(
                                                "member@example.com",
                                                workspace,
                                                created.id(),
                                                new UpdateTicketRequest(0L, editedContent(title)));
                                        return 200;
                                    } catch (KnowledgeException exception) {
                                        return exception.status();
                                    }
                                }));
            }
            start.countDown();
            assertThat(
                            List.of(
                                    futures.get(0).get(10, TimeUnit.SECONDS),
                                    futures.get(1).get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }
        assertThat(knowledge.get("member@example.com", workspace, created.id()).version())
                .isEqualTo(1);
    }

    @Test
    void serializesGeneratedBigintIdsAsStringsBeyondJavascriptPrecision() throws Exception {
        databaseQueries.execute("ALTER TABLE KNOWLEDGE_TICKET ALTER COLUMN ID RESTART WITH 9007199254740993");
        var created = knowledge.create("member@example.com", workspace, request());
        assertThat(created.id()).isEqualTo(9007199254740993L);
        mvc.perform(
                        get("/api/knowledge/tickets/" + created.id())
                                .with(user("member@example.com"))
                                .header("X-Workspace-Id", workspace))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("9007199254740993"))
                .andExpect(jsonPath("$.data.authorId").value(author.toString()));
        var next = knowledge.create("member@example.com", workspace, request());
        assertThat(next.id()).isEqualTo(created.id() + 1);
    }

    @Test
    void publishesImmediatelyForMemberAndAdminAndEnforcesTenantAndActiveMembership() {
        var ticket =
                knowledge.create(
                        "member@example.com", workspaceFor("member@example.com"), request());
        assertThat(ticket.authorId()).isEqualTo(author);
        assertThat(ticket.createdAt()).isNotNull();
        assertThat(ticket.classificationStatus()).isEqualTo("PENDING");
        assertThat(ticket.content()).isEqualTo(content());
        assertThat(
                        knowledge
                                .get(
                                        "admin@example.com",
                                        workspaceFor("admin@example.com"),
                                        ticket.id())
                                .id())
                .isEqualTo(ticket.id());
        assertThat(
                        knowledge.create(
                                "admin@example.com", workspaceFor("admin@example.com"), request()))
                .isNotNull();
        assertThatThrownBy(
                        () ->
                                knowledge.get(
                                        "outsider@example.com",
                                        workspaceFor("outsider@example.com"),
                                        ticket.id()))
                .isInstanceOfSatisfying(
                        KnowledgeException.class, e -> assertThat(e.status()).isEqualTo(404));
        databaseQueries.update("UPDATE ACCOUNT SET STATUS='PENDING' WHERE ID=?", author);
        assertThatThrownBy(
                        () ->
                                knowledge.create(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        request()))
                .hasMessageContaining("Verify your email");
        databaseQueries.update("UPDATE ACCOUNT SET STATUS='ACTIVE' WHERE ID=?", author);
        databaseQueries.update("UPDATE WORKSPACE SET STATUS='PENDING' WHERE ID=?", workspace);
        assertThatThrownBy(
                        () ->
                                knowledge.get(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        ticket.id()))
                .hasMessageContaining("access to this workspace");
    }

    @Test
    void browseUsesStableKeysetsAcrossInsertsAndClassificationChanges() {
        var published = new ArrayList<TicketView>();
        for (int i = 0; i < 25; i++)
            published.add(
                    knowledge.create(
                            "member@example.com", workspaceFor("member@example.com"), request()));
        knowledge.create("outsider@example.com", workspaceFor("outsider@example.com"), request());
        databaseQueries.update("UPDATE KNOWLEDGE_TICKET SET CREATED_AT='2026-10-01T12:00:00Z'");
        var first =
                knowledge.browse(
                        "admin@example.com", workspaceFor("admin@example.com"), null, null, null);
        assertThat(first.items()).hasSize(20);
        var expected =
                published.stream().map(TicketView::id).sorted(Comparator.reverseOrder()).toList();
        assertThat(first.items().stream().map(t -> t.id()))
                .containsExactlyElementsOf(expected.subList(0, 20));
        var newest =
                knowledge.create(
                        "member@example.com", workspaceFor("member@example.com"), request());
        databaseQueries.update(
                "UPDATE KNOWLEDGE_TICKET SET CLASSIFICATION_STATUS='FAILED' WHERE ID=?",
                first.items().getFirst().id());
        var next =
                knowledge.browse(
                        "member@example.com",
                        workspaceFor("member@example.com"),
                        null,
                        20,
                        first.nextCursor());
        assertThat(next.items()).hasSize(5);
        assertThat(next.nextCursor()).isNull();
        assertThat(next.items().stream().map(t -> t.id()))
                .containsExactlyElementsOf(expected.subList(20, 25));
        assertThat(
                        knowledge
                                .browse(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        null,
                                        20,
                                        null)
                                .items()
                                .getFirst()
                                .id())
                .isEqualTo(newest.id());
        assertThat(
                        knowledge
                                .browse(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        null,
                                        500,
                                        null)
                                .items())
                .hasSize(26);
    }

    @Test
    void filtersFullCollectionByWritingTypeAndValidatesCursorContext() {
        for (int i = 0; i < 22; i++)
            knowledge.create("member@example.com", workspaceFor("member@example.com"), request());
        var decision = new TicketContent("Decision", null, "Decision", content().details());
        knowledge.create(
                "member@example.com",
                workspaceFor("member@example.com"),
                new CreateTicketRequest(UUID.randomUUID(), decision));
        databaseQueries.update("UPDATE KNOWLEDGE_TICKET SET CLASSIFICATION_STATUS='FAILED'");
        var coding =
                knowledge.browse(
                        "member@example.com",
                        workspaceFor("member@example.com"),
                        "Coding",
                        20,
                        null);
        assertThat(coding.items())
                .hasSize(20)
                .allSatisfy(
                        t -> {
                            assertThat(t.detailsType()).isEqualTo("Coding");
                            assertThat(t.classificationStatus()).isEqualTo("FAILED");
                        });
        assertThat(
                        knowledge
                                .browse(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        "Coding",
                                        20,
                                        coding.nextCursor())
                                .items())
                .hasSize(2);
        assertThat(
                        knowledge
                                .browse(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        "Decision",
                                        20,
                                        null)
                                .items())
                .hasSize(1);
        assertThat(
                        knowledge
                                .browse(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        "Learning",
                                        20,
                                        null)
                                .items())
                .isEmpty();
        assertThatThrownBy(
                        () ->
                                knowledge.browse(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        "Decision",
                                        20,
                                        coding.nextCursor()))
                .isInstanceOf(KnowledgeException.class);
        assertThatThrownBy(
                        () ->
                                knowledge.browse(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        null,
                                        20,
                                        coding.nextCursor()))
                .isInstanceOf(KnowledgeException.class);
        for (String invalid : List.of("", "unknown", "coding"))
            assertThatThrownBy(
                            () ->
                                    knowledge.browse(
                                            "member@example.com",
                                            workspaceFor("member@example.com"),
                                            invalid,
                                            20,
                                            null))
                    .isInstanceOf(KnowledgeException.class);
        for (String invalid : List.of("", "invalid", "e30", "x".repeat(1025)))
            assertThatThrownBy(
                            () ->
                                    knowledge.browse(
                                            "member@example.com",
                                            workspaceFor("member@example.com"),
                                            null,
                                            20,
                                            invalid))
                    .isInstanceOf(KnowledgeException.class);
        assertThatThrownBy(
                        () ->
                                knowledge.browse(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        null,
                                        0,
                                        null))
                .isInstanceOf(KnowledgeException.class);
    }

    @Test
    void collectionTransportIsLightweightBoundedAndEnforcesMembership() throws Exception {
        knowledge.create("member@example.com", workspaceFor("member@example.com"), request());
        mvc.perform(get("/api/knowledge/tickets")).andExpect(status().isUnauthorized());
        mvc.perform(
                        get("/api/knowledge/tickets")
                                .with(user("member@example.com").roles("MEMBER"))
                                .header("X-Workspace-Id", workspaceFor("member@example.com")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].title").value("Retry safely"))
                .andExpect(jsonPath("$.data.items[0].detailsType").value("Coding"))
                .andExpect(jsonPath("$.data.items[0].content").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].details").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].leaseToken").doesNotExist());
        mvc.perform(
                        get("/api/knowledge/tickets")
                                .with(user("outsider@example.com").roles("MEMBER"))
                                .header("X-Workspace-Id", workspaceFor("outsider@example.com")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
        mvc.perform(
                        get("/api/knowledge/tickets")
                                .param("detailsType", "wrong")
                                .with(user("member@example.com").roles("MEMBER"))
                                .header("X-Workspace-Id", workspaceFor("member@example.com")))
                .andExpect(status().isBadRequest());
        mvc.perform(
                        get("/api/knowledge/tickets")
                                .param("limit", "no")
                                .with(user("member@example.com").roles("MEMBER"))
                                .header("X-Workspace-Id", workspaceFor("member@example.com")))
                .andExpect(status().isBadRequest());
        databaseQueries.update("UPDATE ACCOUNT SET STATUS='PENDING' WHERE ID=?", author);
        mvc.perform(
                        get("/api/knowledge/tickets")
                                .with(user("member@example.com").roles("MEMBER"))
                                .header("X-Workspace-Id", workspaceFor("member@example.com")))
                .andExpect(status().isForbidden());
        databaseQueries.update("UPDATE ACCOUNT SET STATUS='ACTIVE' WHERE ID=?", author);
        databaseQueries.update("UPDATE WORKSPACE SET STATUS='PENDING' WHERE ID=?", workspace);
        mvc.perform(
                        get("/api/knowledge/tickets")
                                .with(user("member@example.com").roles("MEMBER"))
                                .header("X-Workspace-Id", workspaceFor("member@example.com")))
                .andExpect(status().isForbidden());
    }

    @Test
    void concurrentRetriesPublishOnlyOnceAndChangedPayloadIsRejected() throws Exception {
        var request = request();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var one =
                    pool.submit(
                            () ->
                                    knowledge.create(
                                            "member@example.com",
                                            workspaceFor("member@example.com"),
                                            request));
            var two =
                    pool.submit(
                            () ->
                                    knowledge.create(
                                            "member@example.com",
                                            workspaceFor("member@example.com"),
                                            request));
            assertThat(one.get(10, TimeUnit.SECONDS).id())
                    .isEqualTo(two.get(10, TimeUnit.SECONDS).id());
        }
        assertThat(databaseQueries.queryForObject("SELECT COUNT(*) FROM KNOWLEDGE_TICKET", Integer.class))
                .isEqualTo(1);
        var different =
                new TicketContent("Changed", content().capture(), "Coding", content().details());
        assertThatThrownBy(
                        () ->
                                knowledge.create(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        new CreateTicketRequest(request.submissionId(), different)))
                .isInstanceOfSatisfying(
                        KnowledgeException.class, e -> assertThat(e.status()).isEqualTo(409));
    }

    @Test
    void classificationIsSeparateAndPersistsOnlyValidatedCatalogSelections() {
        var ticket =
                knowledge.create(
                        "member@example.com", workspaceFor("member@example.com"), request());
        // Make the job due independently of host/container clock precision.
        databaseQueries.update(
                "UPDATE KNOWLEDGE_TICKET SET NEXT_ATTEMPT_AT=CURRENT_TIMESTAMP-INTERVAL '1 second'"
                        + " WHERE ID=?",
                ticket.id());
        verifyNoInteractions(ai);
        when(ai.classify(eq(content()), anyMap()))
                .thenReturn(List.of("area:backend", "type:coding", "area:backend"));
        worker.runOnce();
        var classified =
                knowledge.get(
                        "member@example.com", workspaceFor("member@example.com"), ticket.id());
        assertThat(classified.classificationStatus()).isEqualTo("COMPLETE");
        assertThat(classified.attributes()).containsExactly("area:backend", "type:coding");
        assertThat(
                        databaseQueries.queryForObject(
                                "SELECT CLASSIFICATION_VERSION FROM KNOWLEDGE_TICKET WHERE ID=?",
                                String.class,
                                ticket.id()))
                .isEqualTo(AttributeCatalog.version(catalog.definitions()));
    }

    @Test
    void personalCapturesAndAbstentionCompleteWithoutAffectingPublication() {
        var content =
                new TicketContent(
                        "An evening with my family",
                        null,
                        "Knowledge",
                        List.of(
                                new TicketContent.DetailBlock(
                                        "paragraph",
                                        "We shared stories over dinner.",
                                        null,
                                        null)));
        var ticket =
                knowledge.create(
                        "member@example.com",
                        workspaceFor("member@example.com"),
                        new CreateTicketRequest(UUID.randomUUID(), content));
        assertThat(
                        databaseQueries.queryForObject(
                                "SELECT CLASSIFICATION_VERSION FROM KNOWLEDGE_TICKET WHERE ID=?",
                                String.class,
                                ticket.id()))
                .isNull();
        databaseQueries.update(
                "UPDATE KNOWLEDGE_TICKET SET NEXT_ATTEMPT_AT=CURRENT_TIMESTAMP-INTERVAL '1 second'"
                        + " WHERE ID=?",
                ticket.id());
        when(ai.classify(eq(content), anyMap()))
                .thenReturn(List.of("type:experience", "area:family"));
        worker.runOnce();
        assertThat(
                        knowledge
                                .get(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        ticket.id())
                                .attributes())
                .containsExactly("type:experience", "area:family");

        // Requeue only this fixture to exercise successful no-match, not provider failure.
        databaseQueries.update(
                "UPDATE KNOWLEDGE_TICKET SET CLASSIFICATION_STATUS='PENDING',"
                        + " NEXT_ATTEMPT_AT=CURRENT_TIMESTAMP-INTERVAL '1 second' WHERE ID=?",
                ticket.id());
        when(ai.classify(eq(content), anyMap())).thenReturn(List.of());
        worker.runOnce();
        var unclassified =
                knowledge.get(
                        "member@example.com", workspaceFor("member@example.com"), ticket.id());
        assertThat(unclassified.classificationStatus()).isEqualTo("COMPLETE");
        assertThat(unclassified.attributes()).isEmpty();
        assertThat(unclassified.content()).isEqualTo(content);
        assertThat(
                        databaseQueries.queryForObject(
                                "SELECT CLASSIFICATION_VERSION FROM KNOWLEDGE_TICKET WHERE ID=?",
                                String.class,
                                ticket.id()))
                .isEqualTo(AttributeCatalog.version(catalog.definitions()));
    }

    @Test
    void invalidOutputAndProviderFailureRetryThreeTimesWithoutUnpublishing() {
        var ticket =
                knowledge.create(
                        "member@example.com", workspaceFor("member@example.com"), request());
        // Make the job due independently of host/container clock precision.
        databaseQueries.update(
                "UPDATE KNOWLEDGE_TICKET SET NEXT_ATTEMPT_AT=CURRENT_TIMESTAMP-INTERVAL '1 second'"
                        + " WHERE ID=?",
                ticket.id());
        when(ai.classify(eq(content()), anyMap())).thenReturn(List.of("invented:attribute"));
        worker.runOnce();
        assertThat(
                        knowledge
                                .get(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        ticket.id())
                                .classificationStatus())
                .isEqualTo("RETRYING");
        when(ai.classify(eq(content()), anyMap()))
                .thenThrow(new IllegalStateException("provider unavailable"));
        for (int i = 0; i < 2; i++) {
            databaseQueries.update(
                    "UPDATE KNOWLEDGE_TICKET SET NEXT_ATTEMPT_AT=CURRENT_TIMESTAMP-INTERVAL '1"
                            + " second'");
            worker.runOnce();
        }
        var published =
                knowledge.get(
                        "member@example.com", workspaceFor("member@example.com"), ticket.id());
        assertThat(published.classificationStatus()).isEqualTo("FAILED");
        assertThat(published.content()).isEqualTo(content());
        assertThat(published.attributes()).isEmpty();
        worker.runOnce();
        verify(ai, times(3)).classify(eq(content()), anyMap());
    }

    @Test
    void databaseCatalogSupportsNewLabelsWithoutCodeChangesAndRetainsInactiveLabels()
            throws Exception {
        assertThat(catalog.definitions()).isNotEmpty();
        databaseQueries.update(
                "INSERT INTO KNOWLEDGE_ATTRIBUTE (ID, DISPLAY_LABEL, DESCRIPTION, SORT_ORDER)"
                        + " VALUES (?, ?, ?, ?)",
                "area:gardening",
                "Gardening",
                "Gardens and plants",
                100);
        try {
            var ticket =
                    knowledge.create(
                            "member@example.com", workspaceFor("member@example.com"), request());
            databaseQueries.update(
                    "UPDATE KNOWLEDGE_TICKET SET NEXT_ATTEMPT_AT=CURRENT_TIMESTAMP-INTERVAL '1"
                            + " second' WHERE ID=?",
                    ticket.id());
            var snapshot = catalog.definitions();
            when(ai.classify(eq(content()), anyMap()))
                    .thenAnswer(
                            invocation -> {
                                assertThat(invocation.<java.util.Map<String, String>>getArgument(1))
                                        .containsEntry("area:gardening", "Gardens and plants");
                                // The in-flight result must retain the version of its actual prompt
                                // snapshot.
                                databaseQueries.update(
                                        "UPDATE KNOWLEDGE_ATTRIBUTE SET ACTIVE=FALSE,"
                                                + " DISPLAY_LABEL='Garden projects' WHERE"
                                                + " ID='area:gardening'");
                                return List.of("area:gardening");
                            });
            worker.runOnce();
            assertThat(
                            knowledge
                                    .get(
                                            "member@example.com",
                                            workspaceFor("member@example.com"),
                                            ticket.id())
                                    .attributes())
                    .containsExactly("area:gardening");
            assertThat(
                            databaseQueries.queryForObject(
                                    "SELECT CLASSIFICATION_VERSION FROM KNOWLEDGE_TICKET WHERE"
                                            + " ID=?",
                                    String.class,
                                    ticket.id()))
                    .isEqualTo(AttributeCatalog.version(snapshot));
            assertThat(catalog.definitions()).doesNotContainKey("area:gardening");
            mvc.perform(
                            get("/api/knowledge/tickets/attributes")
                                    .with(user("member@example.com"))
                                    .header("X-Workspace-Id", workspaceFor("member@example.com")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data['area:gardening']").value("Garden projects"));
            mvc.perform(get("/api/knowledge/tickets/attributes"))
                    .andExpect(status().isUnauthorized());
            mvc.perform(
                            get("/api/knowledge/tickets/attributes")
                                    .with(user("outsider@example.com"))
                                    .header("X-Workspace-Id", workspaceFor("member@example.com")))
                    .andExpect(status().isForbidden());
        } finally {
            databaseQueries.update("DELETE FROM KNOWLEDGE_ATTRIBUTE WHERE ID='area:gardening'");
        }
    }

    @Test
    void emptyActiveCatalogCompletesWithoutCallingTheProvider() {
        var activeIds = catalog.definitions().keySet();
        databaseQueries.update("UPDATE KNOWLEDGE_ATTRIBUTE SET ACTIVE=FALSE");
        try {
            var ticket =
                    knowledge.create(
                            "member@example.com", workspaceFor("member@example.com"), request());
            databaseQueries.update(
                    "UPDATE KNOWLEDGE_TICKET SET NEXT_ATTEMPT_AT=CURRENT_TIMESTAMP-INTERVAL '1"
                            + " second' WHERE ID=?",
                    ticket.id());
            worker.runOnce();
            var result =
                    knowledge.get(
                            "member@example.com", workspaceFor("member@example.com"), ticket.id());
            assertThat(result.classificationStatus()).isEqualTo("COMPLETE");
            assertThat(result.attributes()).isEmpty();
            verifyNoInteractions(ai);
        } finally {
            activeIds.forEach(
                    id -> databaseQueries.update("UPDATE KNOWLEDGE_ATTRIBUTE SET ACTIVE=TRUE WHERE ID=?", id));
        }
    }

    @Test
    void leaseRecoveryFencesStaleWorkersAndEmptyResultsComplete() {
        var ticket =
                knowledge.create(
                        "member@example.com", workspaceFor("member@example.com"), request());
        // Make the job due independently of host/container clock precision.
        databaseQueries.update(
                "UPDATE KNOWLEDGE_TICKET SET NEXT_ATTEMPT_AT=CURRENT_TIMESTAMP-INTERVAL '1 second'"
                        + " WHERE ID=?",
                ticket.id());
        var oldWork = transactions.claim();
        assertThat(oldWork).isNotNull();
        assertThat(transactions.claim()).isNull();
        databaseQueries.update(
                "UPDATE KNOWLEDGE_TICKET SET LEASE_UNTIL=CURRENT_TIMESTAMP-INTERVAL '1 second'");
        var newWork = transactions.claim();
        transactions.complete(oldWork, List.of("area:backend"), catalog.definitions());
        assertThat(
                        knowledge
                                .get(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        ticket.id())
                                .classificationStatus())
                .isEqualTo("PROCESSING");
        transactions.complete(newWork, List.of(), catalog.definitions());
        assertThat(
                        knowledge
                                .get(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        ticket.id())
                                .classificationStatus())
                .isEqualTo("COMPLETE");
        assertThat(
                        knowledge
                                .get(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        ticket.id())
                                .attributes())
                .isEmpty();
    }

    @Test
    void refinementRephrasesOnlyExistingSelectedTextAndNeverMutatesPublication() {
        when(ai.refine(content().title(), "title", RefinementMode.PROOFREAD))
                .thenReturn("Safe retries");
        var result =
                knowledge.refine(
                        "member@example.com",
                        workspaceFor("member@example.com"),
                        new RefinementRequest("title", content()));
        assertThat(result).isEqualTo(new RefinementView("title", "Safe retries"));
        verify(ai).refine(content().title(), "title", RefinementMode.PROOFREAD);
        assertThat(databaseQueries.queryForObject("SELECT COUNT(*) FROM KNOWLEDGE_TICKET", Integer.class))
                .isZero();
        var withoutCapture =
                new TicketContent(content().title(), "", "Coding", content().details());
        assertThatThrownBy(
                        () ->
                                knowledge.refine(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        new RefinementRequest("capture", withoutCapture)))
                .isInstanceOfSatisfying(
                        KnowledgeException.class, e -> assertThat(e.status()).isEqualTo(400));
        verify(ai, never()).refine(eq(""), anyString(), any(RefinementMode.class));
        when(ai.refine(content().title(), "title", RefinementMode.PROOFREAD))
                .thenThrow(new IllegalStateException("offline"));
        assertThatThrownBy(
                        () ->
                                knowledge.refine(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        new RefinementRequest("title", content())))
                .isInstanceOfSatisfying(
                        KnowledgeException.class,
                        e -> assertThat(e.code()).isEqualTo("REFINEMENT_UNAVAILABLE"));
        assertThatThrownBy(
                        () ->
                                knowledge.refine(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        new RefinementRequest("details", content())))
                .isInstanceOfSatisfying(
                        KnowledgeException.class, e -> assertThat(e.status()).isEqualTo(400));
    }

    @Test
    void selectedModeReachesProvider() {
        when(ai.refine(content().title(), "title", RefinementMode.REWRITE))
                .thenReturn("Make every retry safe with a stable key");
        var result =
                knowledge.refine(
                        "member@example.com",
                        workspaceFor("member@example.com"),
                        new RefinementRequest("title", content(), RefinementMode.REWRITE));
        assertThat(result.text()).isEqualTo("Make every retry safe with a stable key");
        verify(ai).refine(content().title(), "title", RefinementMode.REWRITE);
    }

    @Test
    void rejectsRefinementThatExpandsFarBeyondTheOriginalWording() {
        when(ai.refine(content().capture(), "capture", RefinementMode.PROOFREAD))
                .thenReturn(
                        "A long new explanation with facts and suggestions that the user never entered. "
                                .repeat(4));
        assertThatThrownBy(
                        () ->
                                knowledge.refine(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        new RefinementRequest("capture", content())))
                .isInstanceOfSatisfying(
                        KnowledgeException.class,
                        e -> assertThat(e.code()).isEqualTo("REFINEMENT_UNAVAILABLE"));
        assertThat(content().capture()).isEqualTo("Reuse the same idempotency key.");
    }

    @Test
    void publishesWithOmittedCapture() {
        var withoutCapture =
                new TicketContent(content().title(), null, "Coding", content().details());
        var created =
                knowledge.create(
                        "member@example.com",
                        workspaceFor("member@example.com"),
                        new CreateTicketRequest(UUID.randomUUID(), withoutCapture));
        assertThat(
                        knowledge
                                .get(
                                        "member@example.com",
                                        workspaceFor("member@example.com"),
                                        created.id())
                                .content()
                                .capture())
                .isNull();
    }

    @Test
    void refinementModeBindsAtHttpBoundaryAndDefaultsWhenOmitted() throws Exception {
        for (var mode : RefinementMode.values()) {
            when(ai.refine(content().title(), "title", mode)).thenReturn("Safe retries");
            mvc.perform(
                            post("/api/knowledge/tickets/refine")
                                    .with(user("member@example.com").roles("MEMBER"))
                                    .header("X-Workspace-Id", workspaceFor("member@example.com"))
                                    .with(csrf())
                                    .contentType("application/json")
                                    .content(
                                            json.writeValueAsString(
                                                    Map.of(
                                                            "field",
                                                            "title",
                                                            "content",
                                                            content(),
                                                            "mode",
                                                            mode.name()
                                                                    .toLowerCase(
                                                                            java.util.Locale
                                                                                    .ROOT)))))
                    .andExpect(status().isOk());
            verify(ai).refine(content().title(), "title", mode);
        }
        clearInvocations(ai);
        mvc.perform(
                        post("/api/knowledge/tickets/refine")
                                .with(user("member@example.com").roles("MEMBER"))
                                .header("X-Workspace-Id", workspaceFor("member@example.com"))
                                .with(csrf())
                                .contentType("application/json")
                                .content(
                                        json.writeValueAsString(
                                                Map.of(
                                                        "field", "title", "content", content(),
                                                        "mode", "invent"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"))
                .andExpect(
                        result ->
                                assertThat(result.getResolvedException())
                                        .isInstanceOf(
                                                org.springframework.http.converter
                                                        .HttpMessageNotReadableException.class));
        verifyNoInteractions(ai);
        mvc.perform(
                        post("/api/knowledge/tickets/refine")
                                .with(user("member@example.com").roles("MEMBER"))
                                .header("X-Workspace-Id", workspaceFor("member@example.com"))
                                .with(csrf())
                                .contentType("application/json")
                                .content(
                                        json.writeValueAsString(
                                                Map.of("field", "title", "content", content()))))
                .andExpect(status().isOk());
        verify(ai).refine(content().title(), "title", RefinementMode.PROOFREAD);
        assertThat(new RefinementRequest("title", content(), null).mode())
                .isEqualTo(RefinementMode.PROOFREAD);
    }

    @Test
    void refinementTransportReturnsOnlySelectedFieldAndRejectsDetails() throws Exception {
        when(ai.refine(content().capture(), "capture", RefinementMode.PROOFREAD))
                .thenReturn("Reuse a stable key.");
        mvc.perform(
                        post("/api/knowledge/tickets/refine")
                                .with(user("member@example.com").roles("MEMBER"))
                                .header("X-Workspace-Id", workspaceFor("member@example.com"))
                                .with(csrf())
                                .contentType("application/json")
                                .content(
                                        json.writeValueAsString(
                                                new RefinementRequest("capture", content()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.field").value("capture"))
                .andExpect(jsonPath("$.data.text").value("Reuse a stable key."))
                .andExpect(jsonPath("$.data.title").doesNotExist());
        mvc.perform(
                        post("/api/knowledge/tickets/refine")
                                .with(user("member@example.com").roles("MEMBER"))
                                .header("X-Workspace-Id", workspaceFor("member@example.com"))
                                .with(csrf())
                                .contentType("application/json")
                                .content(
                                        json.writeValueAsString(
                                                new RefinementRequest("details", content()))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void transportWrapsKnowledgeEnforcesCsrfAndProvidesProtectedMetricsAndPublicProbes()
            throws Exception {
        mvc.perform(
                        post("/api/knowledge/tickets")
                                .with(user("member@example.com").roles("MEMBER"))
                                .header("X-Workspace-Id", workspaceFor("member@example.com"))
                                .with(csrf())
                                .contentType("application/json")
                                .content(json.writeValueAsString(request())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.classificationStatus").value("PENDING"));
        mvc.perform(
                        post("/api/knowledge/tickets")
                                .with(user("member@example.com").roles("MEMBER"))
                                .header("X-Workspace-Id", workspaceFor("member@example.com"))
                                .contentType("application/json")
                                .content(json.writeValueAsString(request())))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/knowledge/tickets/" + Long.MAX_VALUE))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
        for (var probe : List.of("liveness", "readiness"))
            mvc.perform(get("/actuator/health/" + probe)).andExpect(status().isOk());
        mvc.perform(get("/actuator/metrics")).andExpect(status().isUnauthorized());
        mvc.perform(
                        get("/actuator/metrics")
                                .with(user("member@example.com").roles("MEMBER"))
                                .header("X-Workspace-Id", workspaceFor("member@example.com")))
                .andExpect(status().isForbidden());
        mvc.perform(
                        get("/actuator/metrics/jvm.memory.used")
                                .with(user("admin@example.com").roles("ADMIN"))
                                .header("X-Workspace-Id", workspaceFor("admin@example.com")))
                .andExpect(status().isForbidden());
        mvc.perform(
                        get("/actuator/prometheus")
                                .with(user("admin@example.com").roles("ADMIN"))
                                .header("X-Workspace-Id", workspaceFor("admin@example.com")))
                .andExpect(status().isForbidden());
        databaseQueries.update("UPDATE ACCOUNT SET STATUS='PENDING' WHERE EMAIL='admin@example.com'");
        mvc.perform(
                        get("/actuator/metrics")
                                .with(user("admin@example.com").roles("ADMIN"))
                                .header("X-Workspace-Id", workspaceFor("admin@example.com")))
                .andExpect(status().isForbidden());
    }

    Long workspaceFor(String email) {
        return databaseQueries.queryForObject(
                "SELECT DEFAULT_WORKSPACE_ID FROM ACCOUNT WHERE EMAIL = ?", Long.class, email);
    }
}
