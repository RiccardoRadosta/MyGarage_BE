package com.ilmiogarage.model.entity;

import com.ilmiogarage.model.enums.LegalDocumentType;
import com.ilmiogarage.model.enums.RegistrationFlowOrigin;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "user_legal_acceptances")
public class UserLegalAcceptance {

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(name = "document_type", nullable = false, length = 30)
    private LegalDocumentType documentType;

    @Column(name = "document_version", nullable = false, length = 30)
    private String documentVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "flow_origin", nullable = false, length = 20)
    private RegistrationFlowOrigin flowOrigin;

    @Column(name = "accepted_at", nullable = false, updatable = false)
    private Instant acceptedAt;

    public UserLegalAcceptance() {
    }

    public UserLegalAcceptance(
            User user,
            LegalDocumentType documentType,
            String documentVersion,
            RegistrationFlowOrigin flowOrigin,
            Instant acceptedAt) {
        this.id = UUID.randomUUID();
        this.user = user;
        this.documentType = documentType;
        this.documentVersion = documentVersion;
        this.flowOrigin = flowOrigin;
        this.acceptedAt = acceptedAt != null ? acceptedAt : Instant.now();
    }

    @PrePersist
    public void prePersist() {
        if (this.id == null) {
            this.id = UUID.randomUUID();
        }
        if (this.acceptedAt == null) {
            this.acceptedAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    public LegalDocumentType getDocumentType() {
        return documentType;
    }

    public void setDocumentType(LegalDocumentType documentType) {
        this.documentType = documentType;
    }

    public String getDocumentVersion() {
        return documentVersion;
    }

    public void setDocumentVersion(String documentVersion) {
        this.documentVersion = documentVersion;
    }

    public RegistrationFlowOrigin getFlowOrigin() {
        return flowOrigin;
    }

    public void setFlowOrigin(RegistrationFlowOrigin flowOrigin) {
        this.flowOrigin = flowOrigin;
    }

    public Instant getAcceptedAt() {
        return acceptedAt;
    }

    public void setAcceptedAt(Instant acceptedAt) {
        this.acceptedAt = acceptedAt;
    }
}
