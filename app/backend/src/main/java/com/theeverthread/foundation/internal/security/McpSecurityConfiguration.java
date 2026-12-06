package com.theeverthread.foundation.internal.security;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

import java.net.URI;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "theeverthread.mcp.enabled", havingValue = "true")
class McpSecurityConfiguration {
    private static final String ENDPOINT = "/api/mcp";
    private static final String METADATA = "/.well-known/oauth-protected-resource/api/mcp";
    private static final String SCOPE = "knowledge:publish";

    @Bean
    JwtDecoder mcpJwtDecoder(
            @Value("${theeverthread.mcp.issuer}") String issuer,
            @Value("${theeverthread.registration.public-origin}") String origin) {
        String resource = https(origin, "PUBLIC_ORIGIN").resolve(ENDPOINT).toString();
        var decoder = NimbusJwtDecoder.withIssuerLocation(https(issuer, "MCP_OAUTH_ISSUER").toString())
                .build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                new JwtAudienceValidator(resource),
                jwt -> jwt.getExpiresAt() != null && jwt.getSubject() != null && !jwt.getSubject().isBlank()
                        ? OAuth2TokenValidatorResult.success()
                        : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"))));
        return decoder;
    }

    @Bean
    @Order(1)
    SecurityFilterChain mcpSecurity(
            HttpSecurity http,
            @Qualifier("mcpJwtDecoder") JwtDecoder decoder,
            @Value("${theeverthread.mcp.issuer}") String issuer,
            @Value("${theeverthread.registration.public-origin}") String origin) throws Exception {
        URI base = https(origin, "PUBLIC_ORIGIN");
        String metadata = base.resolve(METADATA).toString();
        String resource = base.resolve(ENDPOINT).toString();
        return http.securityMatcher(ENDPOINT, METADATA)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(auth -> auth.requestMatchers(METADATA).permitAll()
                        .anyRequest().hasAuthority("SCOPE_" + SCOPE))
                .oauth2ResourceServer(oauth -> oauth
                        .protectedResourceMetadata(config -> config.protectedResourceMetadataCustomizer(
                                builder -> builder.resource(resource).authorizationServer(issuer)
                                        .scope(SCOPE).resourceName("The Everthread")
                                        .tlsClientCertificateBoundAccessTokens(false)))
                        .authenticationEntryPoint((request, response, error) -> {
                            String challenge = "Bearer resource_metadata=\"" + metadata
                                    + "\", scope=\"" + SCOPE + "\"";
                            if (error instanceof OAuth2AuthenticationException failure
                                    && "invalid_token".equals(failure.getError().getErrorCode())) {
                                challenge += ", error=\"invalid_token\"";
                            }
                            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, challenge);
                            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                        })
                        .jwt(jwt -> jwt.decoder(decoder)))
                .build();
    }

    private static URI https(String value, String setting) {
        URI uri = URI.create(value);
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getFragment() != null || uri.getQuery() != null) {
            throw new IllegalArgumentException(setting + " must be a valid HTTPS URL.");
        }
        return uri;
    }
}
