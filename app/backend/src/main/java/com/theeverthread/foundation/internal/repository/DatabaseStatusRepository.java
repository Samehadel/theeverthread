package com.theeverthread.foundation.internal.repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.stereotype.Repository;

@Repository
public class DatabaseStatusRepository {
    @PersistenceContext
    private EntityManager entityManager;

    public void checkConnection() {
        entityManager.createNativeQuery("SELECT 1", Integer.class).getSingleResult();
    }
}
