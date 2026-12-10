package com.theeverthread.foundation.controller;

import com.theeverthread.identity.api.exception.IdentityException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public record AuthMode(boolean keycloak) {
    public AuthMode(@Value("${theeverthread.auth.keycloak.enabled:false}") boolean keycloak) {
        this.keycloak = keycloak;
    }

    public record View(boolean keycloak) {}

    public void requireLegacy() {
        if (keycloak) {
            throw new IdentityException(410, "OIDC_REQUIRED",
                    "This endpoint has been retired. Continue through /api/auth/login.");
        }
    }
}
