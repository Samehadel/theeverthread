package com.theeverthread.identity;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;
import com.sun.net.httpserver.*;
import com.theeverthread.JpaTestDatabase;
import com.theeverthread.identity.api.service.OidcAccounts;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.*;
import org.springframework.web.util.UriComponentsBuilder;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers
@Import(JpaTestDatabase.class)
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "theeverthread.auth.keycloak.enabled=true",
        "theeverthread.auth.keycloak.browser-secret=test-browser-secret",
        "theeverthread.registration.delivery.enabled=false"
})
class KeycloakIntegrationTests {
    private static final String API = "theeverthread-api";
    private static final String BROWSER = "theeverthread-browser";
    private static final String STATUS = "/api/integrations/status";
    private static final String TICKETS = "/api/knowledge/tickets";
    private static final String OIDC = "/protocol/openid-connect";
    private static final RSAKey KEY = key();
    private static final RSAKey OTHER_KEY = key();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpServer ISSUER_SERVER = server();
    private static final AtomicInteger REFRESH_REQUESTS = new AtomicInteger();
    private static volatile String nonce;

    @Container
    static PostgreSQLContainer database = new PostgreSQLContainer(DockerImageName
            .parse("pgvector/pgvector:0.8.2-pg17-trixie").asCompatibleSubstituteFor("postgres"));

    @Autowired MockMvc mvc;
    @Autowired JpaTestDatabase db;
    @Autowired OidcAccounts accounts;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", database::getJdbcUrl);
        registry.add("spring.datasource.username", database::getUsername);
        registry.add("spring.datasource.password", database::getPassword);
        registry.add("theeverthread.auth.keycloak.issuer", KeycloakIntegrationTests::issuer);
    }

    @AfterAll
    static void stop() {
        ISSUER_SERVER.stop(0);
    }

    @Test
    void rejectsMissingExpiredWrongSignatureIssuerAudienceAndTokenType() throws Exception {
        mvc.perform(get(STATUS)).andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", org.hamcrest.Matchers.startsWith("Bearer ")));
        mvc.perform(get("/.well-known/oauth-protected-resource"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorization_servers[0]").value(issuer()));
        var service = Map.<String, Object>of("scope", "integration:status");
        var expiry = Instant.now().plusSeconds(300);
        for (String token : List.of(
                token(KEY, issuer(), "machine", API, Instant.now().minusSeconds(300), service),
                token(OTHER_KEY, issuer(), "machine", API, expiry, service),
                token(KEY, issuer() + "/other", "machine", API, expiry, service),
                token(KEY, issuer(), "machine", "other-api", expiry, service),
                token(KEY, issuer(), "machine", API, expiry, Map.of("typ", "ID")))) {
            mvc.perform(get(STATUS).header("Authorization", "Bearer " + token))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void machineNeedsItsApiRoleAndScopeAndCannotUseAWorkspace() throws Exception {
        var role = Map.of(API, Map.of("roles", List.of("service-status")));
        var otherRole = Map.of("other-api", Map.of("roles", List.of("service-status")));
        for (var claims : List.<Map<String, Object>>of(
                Map.of("scope", "integration:status"),
                Map.of("scope", "integration:status", "resource_access", otherRole),
                Map.of("resource_access", role))) {
            mvc.perform(get(STATUS).header("Authorization", bearer("machine", claims)))
                    .andExpect(status().isForbidden());
        }

        var machine = bearer("machine", Map.of(
                "scope", "integration:status knowledge:read", "resource_access", role));
        mvc.perform(get(STATUS).header("Authorization", machine)).andExpect(status().isOk());
        mvc.perform(get(TICKETS).header("Authorization", machine).header("X-Workspace-Id", 1))
                .andExpect(status().isForbidden());
    }

    @Test
    void matchesExistingAccountByIssuerAndSubjectAndPreservesWorkspacePermissions() throws Exception {
        Long id = db.queryForObject("""
                INSERT INTO ACCOUNT (EMAIL, FULL_NAME, PASSWORD_HASH, STATUS, UPDATED_AT)
                VALUES ('existing@example.test', 'Existing User', 'legacy-hash', 'ACTIVE', NOW())
                RETURNING ID
                """, Long.class);
        assertThatThrownBy(() -> accounts.browserLogin(issuer(), "unrecognized",
                "existing@example.test", "Unrecognized")).hasMessageContaining("could not be linked");

        db.update("INSERT INTO OIDC_IDENTITY (ISSUER, SUBJECT_ID, ACCOUNT_ID) VALUES (?1, ?2, ?3)",
                issuer(), "existing-subject", id);
        assertThat(accounts.linkedEmail(issuer() + "/other", "existing-subject")).isEmpty();
        assertThat(accounts.browserLogin(issuer(), "existing-subject",
                "changed@example.test", "Name from IdP")).isEqualTo("existing@example.test");
        mvc.perform(get(TICKETS).header("Authorization", bearer("existing-subject",
                        Map.of("scope", "knowledge:read", "email", "changed@example.test")))
                        .header("X-Workspace-Id", Long.MAX_VALUE))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("WORKSPACE_ACCESS_DENIED"));
    }

    @Test
    void browserUsesPkceCreatesAProfileAndLogsOutWithoutALegacyRefreshCookie() throws Exception {
        mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json")
                        .content("{\"email\":\"person@example.test\",\"password\":\"example\"}"))
                .andExpect(status().isGone());
        mvc.perform(get("/api/auth/login?signup=true"))
                .andExpect(redirectedUrl("/api/auth/oauth/authorize/" + BROWSER + "?signup=true"));
        var session = browserSession("test-code");
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value("oidc-browser@example.test"))
                .andExpect(jsonPath("$.data.workspaces.length()").value(1));
        mvc.perform(post("/api/auth/logout").session(session))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/logout").session(session).with(csrf()))
                .andExpect(status().isNoContent())
                .andExpect(header().string("X-Logout-Location", org.hamcrest.Matchers.startsWith(issuer() + OIDC + "/logout")));
        assertThat(session.isInvalid()).isTrue();
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void browserRefreshesThroughTheProviderAndEndsItsSessionWhenRefreshIsRejected() throws Exception {
        int before = REFRESH_REQUESTS.get();
        var renewable = browserSession("renewable");
        mvc.perform(get("/api/auth/me").session(renewable)).andExpect(status().isOk());
        assertThat(REFRESH_REQUESTS.get()).isEqualTo(before + 1);
        mvc.perform(get("/api/auth/me").session(renewable)).andExpect(status().isOk());
        assertThat(REFRESH_REQUESTS.get()).isEqualTo(before + 1);

        var revoked = browserSession("revoked");
        mvc.perform(get("/api/auth/me").session(revoked)).andExpect(status().isUnauthorized());
        assertThat(revoked.isInvalid()).isTrue();
    }

    private MockHttpSession browserSession(String code) throws Exception {
        var authorization = mvc.perform(get("/api/auth/oauth/authorize/" + BROWSER + "?signup=true"))
                .andExpect(status().isFound()).andReturn();
        var redirect = UriComponentsBuilder.fromUriString(authorization.getResponse().getRedirectedUrl()).build();
        var parameters = redirect.getQueryParams();
        assertThat(redirect.getPath()).endsWith(OIDC + "/registrations");
        assertThat(parameters.getFirst("code_challenge_method")).isEqualTo("S256");
        assertThat(parameters.getFirst("code_challenge")).isNotBlank();
        nonce = parameters.getFirst("nonce");
        assertThat(nonce).isNotBlank();

        var start = (MockHttpSession) authorization.getRequest().getSession(false);
        var callback = mvc.perform(get("/api/auth/oauth/callback/" + BROWSER).session(start)
                        .param("code", code).param("state", java.net.URLDecoder.decode(parameters.getFirst("state"), StandardCharsets.UTF_8)))
                .andExpect(redirectedUrl("/login?oidc=success"))
                .andExpect(cookie().doesNotExist("THEEVERTHREAD_REFRESH"))
                .andReturn();
        return (MockHttpSession) callback.getRequest().getSession(false);
    }

    private static String bearer(String subject, Map<String, Object> claims) throws JOSEException {
        return "Bearer " + token(KEY, issuer(), subject, API, Instant.now().plusSeconds(300), claims);
    }

    private static String token(RSAKey key, String issuer, String subject, String audience,
                                Instant expiry, Map<String, Object> extra) throws JOSEException {
        var claims = new JWTClaimsSet.Builder().issuer(issuer).subject(subject).audience(audience)
                .issueTime(Date.from(Instant.now().minusSeconds(330)))
                .expirationTime(Date.from(expiry)).claim("typ", "Bearer");
        extra.forEach(claims::claim);
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(), claims.build());
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private static RSAKey key() {
        try {
            return new RSAKeyGenerator(2048).keyID("test-key").generate();
        } catch (JOSEException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String issuer() {
        return "http://127.0.0.1:" + ISSUER_SERVER.getAddress().getPort() + "/realms/everthread";
    }

    private static HttpServer server() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/realms/everthread" + OIDC + "/certs",
                    request -> reply(request, new JWKSet(KEY.toPublicJWK()).toString()));
            server.createContext("/realms/everthread" + OIDC + "/token", request -> {
                var body = new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (body.contains("grant_type=refresh_token")) {
                    REFRESH_REQUESTS.incrementAndGet();
                    if (body.contains("refresh_token=revoked")) {
                        reply(request, 400, "{\"error\":\"invalid_grant\"}");
                    } else {
                        reply(request, 200, JSON.writeValueAsString(Map.of(
                                "access_token", "renewed-by-idp", "token_type", "Bearer", "expires_in", 300,
                                "refresh_token", "rotated-by-idp")));
                    }
                    return;
                }
                if (!body.contains("code_verifier=")) {
                    request.sendResponseHeaders(400, -1);
                    request.close();
                    return;
                }
                try {
                    String id = token(KEY, issuer(), "browser-subject", BROWSER,
                            Instant.now().plusSeconds(300), Map.of("nonce", nonce, "email_verified", true,
                                    "email", "oidc-browser@example.test", "name", "Browser Account"));
                    boolean revoked = body.contains("code=revoked");
                    int expires = revoked || body.contains("code=renewable") ? 15 : 300;
                    reply(request, JSON.writeValueAsString(Map.of("access_token", "opaque-for-test",
                            "token_type", "Bearer", "expires_in", expires, "id_token", id,
                            "refresh_token", revoked ? "revoked" : "issued-by-idp")));
                } catch (JOSEException exception) {
                    throw new IOException(exception);
                }
            });
            server.start();
            return server;
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void reply(HttpExchange exchange, String json) throws IOException {
        reply(exchange, 200, json);
    }

    private static void reply(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        try (var output = exchange.getResponseBody()) {
            output.write(body);
        }
    }
}
