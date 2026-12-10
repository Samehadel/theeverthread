package com.theeverthread.foundation.controller;

import com.theeverthread.foundation.internal.security.RefreshSessions;
import com.theeverthread.foundation.internal.security.SessionLogin;
import com.theeverthread.identity.api.dto.*;
import com.theeverthread.identity.api.dto.IdentityViews.AccountView;
import com.theeverthread.identity.api.service.InvitationAcceptanceService;

import jakarta.servlet.http.*;
import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** HTTP session orchestration around Identity's committed registration transaction. */
@RestController
@RequestMapping("/api/auth/invitation")
@RequiredArgsConstructor
public class InvitationAcceptanceController {
    private final InvitationAcceptanceService acceptance;
    private final SessionLogin login;
    private final RefreshSessions refresh;
    private final AuthMode authMode;

    @PostMapping("/preview")
    public InvitationAcceptanceView preview(
            @Valid @RequestBody InvitationLinkRequest body,
            Authentication principal,
            HttpServletRequest request,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        var result = acceptance.preview(body);
        return result;
    }

    @PostMapping("/accept")
    public AccountView accept(
            @Valid @RequestBody MemberRegistrationRequest body,
            Authentication principal,
            HttpServletRequest request,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        if (authMode.keycloak()) {
            if (principal == null || body.password() != null || body.fullName() != null) {
                throw new com.theeverthread.identity.api.exception.IdentityException(
                        401, "SIGN_IN_REQUIRED", "Sign in through Keycloak before accepting.");
            }
            return acceptance.accept(body, principal.getName());
        }
        // Commit acceptance before session creation. A retry sees the used-link result, never a
        // login grant.
        var account = acceptance.accept(body, principal == null ? null : principal.getName());
        clearSession(principal, request, response);
        var authentication =
                UsernamePasswordAuthenticationToken.authenticated(
                        account.email(), null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        login.establish(authentication, request, response);
        return account;
    }

    private void clearSession(
            Authentication principal, HttpServletRequest request, HttpServletResponse response) {
        refresh.revoke(request);
        refresh.write(response, null);
        new SecurityContextLogoutHandler().logout(request, response, principal);
    }
}
