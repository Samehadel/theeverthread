package com.theeverthread.foundation.internal.security;

import com.theeverthread.identity.api.exception.IdentityException;
import com.theeverthread.identity.api.service.OidcAccounts;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.*;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.*;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.core.oidc.user.*;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.WebUtils;

import java.io.IOException;

@Component
@ConditionalOnProperty(name = "theeverthread.auth.keycloak.enabled", havingValue = "true")
class KeycloakBrowser {
    private final OidcAccounts identities;
    private final OidcUserService users = new OidcUserService();
    private final DefaultOAuth2AuthorizedClientManager clients;

    KeycloakBrowser(OidcAccounts identities, ClientRegistrationRepository registrations,
                    OAuth2AuthorizedClientRepository repository) {
        this.identities = identities;
        clients = new DefaultOAuth2AuthorizedClientManager(registrations, repository);
        clients.setAuthorizedClientProvider(
                OAuth2AuthorizedClientProviderBuilder.builder().refreshToken().build());
    }

    OidcUser load(org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest request) {
        var oidc = users.loadUser(request);
        var issuer = oidc.getIdToken().getClaimAsString("iss");
        var subject = oidc.getSubject();
        if (subject == null || subject.isBlank() || subject.length() > 255) {
            throw new OAuth2AuthenticationException(new OAuth2Error("invalid_subject"));
        }
        try {
            var email = identities.browserLogin(issuer, subject,
                    Boolean.TRUE.equals(oidc.getEmailVerified()) ? oidc.getEmail() : null,
                    oidc.getFullName());
            return new DefaultOidcUser(oidc.getAuthorities(), oidc.getIdToken(), oidc.getUserInfo()) {
                @Override
                public String getName() {
                    return email;
                }
            };
        } catch (IdentityException failure) {
            throw new OAuth2AuthenticationException(new OAuth2Error(failure.code()), failure);
        }
    }

    /** A legacy session cannot survive cutover; a Keycloak session needs a current authorized client. */
    OncePerRequestFilter sessionFilter() {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                            FilterChain chain) throws ServletException, IOException {
                var authentication = SecurityContextHolder.getContext().getAuthentication();
                if (authentication != null) {
                    var session = request.getSession(false);
                    if (session == null || !validSession(request, response, session, authentication)) {
                        if (session != null) session.invalidate();
                        SecurityContextHolder.clearContext();
                    }
                }
                chain.doFilter(request, response);
            }
        };
    }

    private boolean validSession(HttpServletRequest request, HttpServletResponse response,
                                 HttpSession session,
                                 org.springframework.security.core.Authentication authentication) {
        if (!(authentication instanceof OAuth2AuthenticationToken oauth)
                || !KeycloakSettings.BROWSER.equals(oauth.getAuthorizedClientRegistrationId())) {
            return false;
        }
        synchronized (WebUtils.getSessionMutex(session)) {
            try {
                var client = clients.authorize(OAuth2AuthorizeRequest
                        .withClientRegistrationId(KeycloakSettings.BROWSER)
                        .principal(oauth)
                        .attribute(HttpServletRequest.class.getName(), request)
                        .attribute(HttpServletResponse.class.getName(), response)
                        .build());
                return client != null && client.getAccessToken().getExpiresAt() != null
                        && client.getAccessToken().getExpiresAt().isAfter(java.time.Instant.now());
            } catch (OAuth2AuthorizationException failure) {
                return false;
            }
        }
    }
}
