package com.theeverthread.identity.api.service;

import java.util.Optional;

public interface OidcAccounts {
    Optional<String> linkedEmail(String issuer, String subject);

    String browserLogin(String issuer, String subject, String verifiedEmail, String fullName);
}
