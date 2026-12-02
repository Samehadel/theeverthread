package com.theeverthread.identity.internal.repository;

import com.theeverthread.identity.internal.entity.AccountEntity;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface RegistrationLocks extends Repository<AccountEntity, Long> {
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:key, 0))", nativeQuery = true)
    Integer lock(String key);
}
