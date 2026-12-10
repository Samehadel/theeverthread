package com.theeverthread.foundation.internal.security;

import com.theeverthread.identity.api.service.OidcAccounts;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

import java.time.Instant;
import java.util.*;

@Configuration
@EnableMethodSecurity
@ConditionalOnProperty(name = "theeverthread.auth.keycloak.enabled", havingValue = "true")
class KeycloakResourceServer {
    static final String SERVICE_STATUS = "/api/integrations/status";
    private static final OAuth2Error INVALID = new OAuth2Error("invalid_token",
            "An unexpired access token for the Everthread API is required.", null);

    @Bean
    JwtDecoder keycloakApiDecoder(KeycloakSettings settings) {
        var decoder = NimbusJwtDecoder.withJwkSetUri(
                settings.transport() + KeycloakSettings.OIDC + "/certs").build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(settings.issuer()),
                KeycloakResourceServer::validateAccessToken));
        return decoder;
    }

    private static OAuth2TokenValidatorResult validateAccessToken(Jwt jwt) {
        if (jwt.getExpiresAt() == null || !jwt.getExpiresAt().isAfter(Instant.now())
                || jwt.getSubject() == null || jwt.getSubject().isBlank()
                || jwt.getSubject().length() > 255
                || !List.of(KeycloakSettings.API).equals(jwt.getAudience())
                || !"Bearer".equals(jwt.getClaimAsString("typ"))) {
            return OAuth2TokenValidatorResult.failure(INVALID);
        }
        return OAuth2TokenValidatorResult.success();
    }

    @Bean
    @Order(2)
    SecurityFilterChain keycloakApi(HttpSecurity http, JwtDecoder keycloakApiDecoder,
                                    OidcAccounts identities, KeycloakSettings settings) throws Exception {
        var service = PathPatternRequestMatcher.withDefaults().matcher(SERVICE_STATUS);
        var api = PathPatternRequestMatcher.withDefaults().matcher("/api/**");
        var metadata = PathPatternRequestMatcher.withDefaults().matcher("/.well-known/oauth-protected-resource");
        return http.securityMatcher(request ->
                        service.matches(request) || metadata.matches(request) || (api.matches(request)
                                && request.getHeader("Authorization") != null))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.disable())
                .requestCache(cache -> cache.disable())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(metadata).permitAll()
                        .requestMatchers(HttpMethod.GET, SERVICE_STATUS).hasAuthority("SCOPE_integration:status")
                        .requestMatchers(HttpMethod.GET, "/api/knowledge/tickets", "/api/knowledge/tickets/*")
                        .access((authentication, context) -> {
                            var token = authentication.get();
                            return new org.springframework.security.authorization.AuthorizationDecision(
                                    token instanceof JwtAuthenticationToken
                                            && hasAuthority(token, "SCOPE_knowledge:read")
                                            && hasAuthority(token, "LINKED_ACCOUNT"));
                        })
                        .anyRequest().denyAll())
                .oauth2ResourceServer(resource -> resource
                        .protectedResourceMetadata(config -> config.protectedResourceMetadataCustomizer(
                                builder -> builder.resource(settings.origin())
                                        .authorizationServer(settings.issuer())
                                        .scope("integration:status")
                                        .scope("knowledge:read")))
                        .jwt(jwt -> jwt.decoder(keycloakApiDecoder)
                                .jwtAuthenticationConverter(token -> authentication(token, identities))))
                .build();
    }

    private static boolean hasAuthority(org.springframework.security.core.Authentication authentication,
                                        String authority) {
        return authentication.getAuthorities().stream().anyMatch(grant -> authority.equals(grant.getAuthority()));
    }

    private JwtAuthenticationToken authentication(Jwt jwt, OidcAccounts identities) {
        var authorities = new ArrayList<>(new JwtGrantedAuthoritiesConverter().convert(jwt));
        addRoles(authorities, jwt.getClaimAsMap("realm_access"), "ROLE_");
        var resources = jwt.getClaimAsMap("resource_access");
        if (resources != null) addRoles(authorities, resources.get(KeycloakSettings.API), "ROLE_API_");
        var email = identities.linkedEmail(jwt.getClaimAsString("iss"), jwt.getSubject());
        email.ifPresent(value -> authorities.add(new SimpleGrantedAuthority("LINKED_ACCOUNT")));
        return new JwtAuthenticationToken(jwt, authorities, email.orElse(jwt.getSubject()));
    }

    private static void addRoles(List<org.springframework.security.core.GrantedAuthority> authorities,
                                 Object access, String prefix) {
        if (access instanceof Map<?, ?> map && map.get("roles") instanceof Collection<?> roles) {
            for (Object role : roles) {
                if (role instanceof String name && !name.isBlank()) {
                    authorities.add(new SimpleGrantedAuthority(prefix + name));
                }
            }
        }
    }
}
