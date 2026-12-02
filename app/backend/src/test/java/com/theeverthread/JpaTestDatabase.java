package com.theeverthread;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.core.convert.support.DefaultConversionService;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Native JPA queries for integration fixtures and database assertions. */
@TestComponent
@Repository
@Transactional
public class JpaTestDatabase {
    @PersistenceContext
    private EntityManager entityManager;

    public void execute(String sql) {
        update(sql);
    }

    public int update(String sql, Object... parameters) {
        return query(sql, parameters).executeUpdate();
    }

    // Fixtures also use INSERT ... RETURNING through this method.
    public <T> T queryForObject(String sql, Class<T> type, Object... parameters) {
        return convert(query(sql, parameters).getSingleResult(), type);
    }

    public <T> List<T> queryForList(String sql, Class<T> type) {
        List<?> rows = query(sql).getResultList();
        return rows.stream().map(value -> convert(value, type)).toList();
    }

    private Query query(String sql, Object... parameters) {
        Query query = entityManager.createNativeQuery(sql);
        for (int index = 0; index < parameters.length; index++) {
            query.setParameter(index + 1, parameters[index]);
        }
        return query;
    }

    private static <T> T convert(Object value, Class<T> type) {
        return DefaultConversionService.getSharedInstance().convert(value, type);
    }
}
