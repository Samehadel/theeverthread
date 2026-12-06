package com.theeverthread.identity.internal.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Entity
@Table(name = "OIDC_IDENTITY")
@Getter
@NoArgsConstructor
public class OidcIdentity {
    @Embeddable
    public record Key(
            @Column(length = 512) String issuer,
            @Column(name = "SUBJECT_ID", length = 255) String subject)
            implements Serializable {}

    @EmbeddedId
    private Key id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ACCOUNT_ID", nullable = false)
    private AccountEntity account;

    public OidcIdentity(Key id, AccountEntity account) {
        this.id = id;
        this.account = account;
    }
}
