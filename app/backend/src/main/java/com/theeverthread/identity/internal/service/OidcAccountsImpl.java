package com.theeverthread.identity.internal.service;

import com.theeverthread.identity.api.exception.IdentityException;
import com.theeverthread.identity.api.service.OidcAccounts;
import com.theeverthread.identity.internal.entity.*;
import com.theeverthread.identity.internal.repository.*;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Optional;

@Service
@RequiredArgsConstructor
class OidcAccountsImpl implements OidcAccounts {
    private final OidcIdentityRepository identities;
    private final AccountRepository accounts;
    private final RegistrationLocks locks;
    private final WorkspaceAccess workspaces;
    private final Validator validator;
    private final Clock clock;

    private record Profile(@Email @NotBlank @Size(max = 254) String email,
                           @NotBlank @Size(max = 200) String name) {}

    @Override
    @Transactional(readOnly = true)
    public Optional<String> linkedEmail(String issuer, String subject) {
        return identities.findById(new OidcIdentity.Key(issuer, subject))
                .map(OidcIdentity::getAccount)
                .filter(AccountEntity::isActive)
                .map(AccountEntity::getEmail);
    }

    @Override
    @Transactional
    public String browserLogin(String issuer, String subject, String verifiedEmail, String fullName) {
        var key = new OidcIdentity.Key(issuer, subject);
        locks.lock("oidc:" + issuer + ":" + subject);
        var linked = identities.findById(key);
        if (linked.isPresent()) {
            var account = linked.get().getAccount();
            if (!account.isActive()) throw unavailable();
            return account.getEmail();
        }

        // A verified email can create a profile. Existing profiles require an operator-reviewed link.
        String email = verifiedEmail == null ? "" : IdentityServiceImpl.normalizeEmail(verifiedEmail);
        String name = fullName == null ? "" : fullName.trim();
        if (!validator.validate(new Profile(email, name)).isEmpty()) throw unavailable();
        locks.lock("email:" + email);
        if (accounts.findByEmail(email).isPresent()) throw unavailable();

        var account = new AccountEntity();
        account.setEmail(email);
        account.setFullName(name);
        account.setPasswordHash("!oauth:keycloak");
        account.setStatus(AccountStatus.ACTIVE);
        account.setUpdatedAt(clock.instant());
        accounts.save(account);
        workspaces.provisionDefault(account);
        identities.save(new OidcIdentity(key, account));
        return email;
    }

    private IdentityException unavailable() {
        return new IdentityException(403, "IDENTITY_LINK_REQUIRED",
                "Sign-in could not be linked. Verify your email or contact support for an existing account.");
    }
}
