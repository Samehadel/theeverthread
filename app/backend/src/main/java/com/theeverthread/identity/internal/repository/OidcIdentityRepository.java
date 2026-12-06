package com.theeverthread.identity.internal.repository;

import com.theeverthread.identity.internal.entity.OidcIdentity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OidcIdentityRepository extends JpaRepository<OidcIdentity, OidcIdentity.Key> {}
