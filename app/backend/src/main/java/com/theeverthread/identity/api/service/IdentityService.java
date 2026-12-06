package com.theeverthread.identity.api.service;

import com.theeverthread.identity.api.dto.*;
import com.theeverthread.identity.api.dto.IdentityViews.*;

public interface IdentityService {
    PendingView register(RegistrationRequest request);

    PendingView deliveryStatus(String email);

    PendingView resend(String email);

    VerificationView verify(Long id, String token);

    CredentialsView credentials(String email);

    AccountView current(String email);

    AccountView activeAccount(Long id);

    AccountView current(String email, Long workspaceId);
}
