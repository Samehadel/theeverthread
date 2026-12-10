package com.theeverthread.foundation.internal.security;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;

/** The browser sees the canonical issuer; servers may use a private transport URL. */
@Component
@ConditionalOnProperty(name = "theeverthread.auth.keycloak.enabled", havingValue = "true")
record KeycloakSettings(String issuer, String transport, String origin, String secret) {
    static final String BROWSER = "theeverthread-browser";
    static final String API = "theeverthread-api";
    static final String OIDC = "/protocol/openid-connect";

    @org.springframework.beans.factory.annotation.Autowired
    KeycloakSettings(Environment environment) {
        this(endpoint(environment.getRequiredProperty("theeverthread.auth.keycloak.issuer")),
                environment.getProperty("theeverthread.auth.keycloak.backchannel", ""),
                endpoint(environment.getRequiredProperty("theeverthread.registration.public-origin")),
                environment.getRequiredProperty("theeverthread.auth.keycloak.browser-secret"));
    }

    KeycloakSettings {
        if (transport.isBlank()) transport = issuer;
        transport = endpoint(transport);
        if (issuer.length() > 512 || secret.isBlank()) {
            throw new IllegalArgumentException("Configure the Keycloak issuer and browser secret.");
        }
    }

    String logoutLocation() {
        return UriComponentsBuilder.fromUriString(issuer + OIDC + "/logout")
                .queryParam("client_id", BROWSER)
                .queryParam("post_logout_redirect_uri", origin + "/login")
                .build().encode().toUriString();
    }

    private static String endpoint(String value) {
        URI uri = URI.create(value);
        boolean loopback = "127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost());
        if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                || uri.getRawFragment() != null || value.endsWith("/")
                || !("https".equals(uri.getScheme()) || ("http".equals(uri.getScheme()) && loopback))) {
            throw new IllegalArgumentException("Use an HTTPS URL or a local loopback HTTP URL, without trailing slash.");
        }
        return value;
    }
}
