package com.theeverthread.foundation.controller;

import com.theeverthread.foundation.internal.security.RefreshSessions;
import com.theeverthread.foundation.internal.security.SessionLogin;
import com.theeverthread.identity.api.dto.IdentityViews.AccountView;
import com.theeverthread.identity.api.exception.IdentityException;
import com.theeverthread.identity.api.service.IdentityService;

import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import org.springframework.security.authentication.*;
import org.springframework.security.core.*;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class SessionController {
    private final AuthenticationManager authentication;
    private final SessionLogin login;
    private final IdentityService identity;
    private final RefreshSessions refresh;
    private final java.time.Clock clock;
    private final AuthMode authMode;

    public SessionController(
            AuthenticationManager authentication,
            SessionLogin login,
            IdentityService identity,
            RefreshSessions refresh,
            java.time.Clock clock, AuthMode authMode) {
        this.authMode = authMode;
        this.clock = clock;
        this.refresh = refresh;
        this.authentication = authentication;
        this.login = login;
        this.identity = identity;
    }

    public record LoginRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotNull @Size(max = 128) String password) {}

    public record CsrfView(String token, String headerName) {}

    @GetMapping("/csrf")
    public CsrfView csrf(CsrfToken token) {
        return new CsrfView(token.getToken(), token.getHeaderName());
    }

    @GetMapping("/mode")
    public AuthMode.View mode(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return new AuthMode.View(authMode.keycloak());
    }

    @GetMapping("/login")
    public void startLogin(@RequestParam(defaultValue = "false") boolean signup,
                           HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setStatus(HttpServletResponse.SC_FOUND);
        response.setHeader("Location", authMode.keycloak()
                ? "/api/auth/oauth/authorize/theeverthread-browser" + (signup ? "?signup=true" : "")
                : signup ? "/signup" : "/login");
    }

    @PostMapping("/login")
    public AccountView login(
            @Valid @RequestBody LoginRequest body,
            HttpServletRequest request,
            HttpServletResponse response) {
        authMode.requireLegacy();
        try {
            var principal =
                    authentication.authenticate(
                            UsernamePasswordAuthenticationToken.unauthenticated(
                                    body.email().trim().toLowerCase(java.util.Locale.ROOT),
                                    body.password()));
            login.establish(principal, request, response);
            com.theeverthread.foundation.internal.security.SocialLoginState.authenticated(
                    request, principal.getName(), clock.instant());
            return identity.current(principal.getName());
        } catch (AuthenticationException exception) {
            throw new IdentityException(
                    401,
                    "LOGIN_FAILED",
                    "Unable to log in. Check your email and password and verify your email before"
                            + " trying again.");
        }
    }

    @PostMapping("/refresh")
    public AccountView refresh(HttpServletRequest request, HttpServletResponse response) {
        if (authMode.keycloak()) {
            throw new IdentityException(401, "SESSION_EXPIRED", "Sign in again through Keycloak.");
        }
        var grant = refresh.consume(request);
        if (grant == null) {
            refresh.write(response, null);
            throw new IdentityException(
                    401, "SESSION_EXPIRED", "Your session has expired. Please log in again.");
        }
        var principal =
                UsernamePasswordAuthenticationToken.authenticated(
                        grant.email(),
                        null,
                        java.util.List.of(
                                new org.springframework.security.core.authority
                                        .SimpleGrantedAuthority("ROLE_" + grant.role())));
        login.restore(principal, request, response);
        refresh.write(response, grant);
        return identity.current(grant.email());
    }

    @GetMapping("/me")
    public AccountView me(Authentication principal) {
        return identity.current(principal.getName());
    }
}
