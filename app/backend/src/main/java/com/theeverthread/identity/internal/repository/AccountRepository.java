package com.theeverthread.identity.internal.repository;

import com.theeverthread.identity.internal.entity.*;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;

import java.time.Instant;
import java.util.*;

public interface AccountRepository extends JpaRepository<AccountEntity, Long> {
    Optional<AccountEntity> findByEmail(String email);

    @Query("select a.email from AccountEntity a where a.id = :id")
    Optional<String> emailForId(Long id);

    @Query(
            "select a.email from AccountEntity a where a.status ="
                + " com.theeverthread.identity.internal.entity.AccountStatus.PENDING and"
                + " a.updatedAt < :cutoff order by a.updatedAt")
    List<String> abandonedEmails(Instant cutoff, Pageable page);

    @Modifying
    @Query("delete from AccountEntity a where a.id = :id")
    void deleteAbandoned(Long id);
}
