package com.theeverthread.foundation.internal.security;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@ConditionalOnProperty(name = "theeverthread.auth.keycloak.enabled", havingValue = "true")
class IntegrationStatusController {
    @GetMapping(KeycloakResourceServer.SERVICE_STATUS)
    @PreAuthorize("hasAuthority('ROLE_API_service-status')")
    public Map<String, String> status() {
        return Map.of("status", "UP");
    }
}
