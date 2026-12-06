package com.theeverthread.identity.controller;

import com.theeverthread.identity.api.dto.*;
import com.theeverthread.identity.api.dto.IdentityViews.*;
import com.theeverthread.identity.api.service.IdentityService;

import com.theeverthread.identity.api.exception.IdentityException;
import org.springframework.beans.factory.annotation.Value;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/registration")
public class RegistrationController {
    private final IdentityService identity;
    private final boolean keycloak;

    public RegistrationController(IdentityService identity,
                                  @Value("${theeverthread.auth.keycloak.enabled:false}") boolean keycloak) {
        this.keycloak = keycloak;
        this.identity = identity;
    }

    public record ResendRequest(@NotBlank @Email @Size(max = 254) String email) {}

    @PostMapping
    public PendingView register(@Valid @RequestBody RegistrationRequest request) {
        requireLegacy();
        return identity.register(request);
    }

    @PostMapping("/resend")
    public PendingView resend(@Valid @RequestBody ResendRequest request) {
        requireLegacy();
        return identity.resend(request.email());
    }

    @PostMapping("/status")
    public PendingView deliveryStatus(@Valid @RequestBody ResendRequest request) {
        requireLegacy();
        return identity.deliveryStatus(request.email());
    }
    private void requireLegacy() {
        if (keycloak) {
            throw new IdentityException(410, "OIDC_REQUIRED", "Register through /api/auth/login?signup=true.");
        }
    }
}
