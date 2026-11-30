package com.ilmiogarage.model.entity;

import com.ilmiogarage.model.enums.GooglePurchaseOwnershipStatus;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "google_purchase_ownerships")
public class GooglePurchaseOwnership {

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Column(nullable = false, length = 30)
    private String provider = "GOOGLE_PLAY";

    @Column(name = "purchase_token_hash", nullable = false, length = 64)
    private String purchaseTokenHash;

    @Column(name = "owner_account_hash", nullable = false, length = 64)
    private String ownerAccountHash;

    @Column(name = "linked_token_hash", length = 64)
    private String linkedTokenHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private GooglePurchaseOwnershipStatus status = GooglePurchaseOwnershipStatus.ACTIVE;

    @Column(name = "first_associated_at", nullable = false)
    private Instant firstAssociatedAt;

    @Column(name = "last_verified_at", nullable = false)
    private Instant lastVerifiedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public GooglePurchaseOwnership() {
    }

    public GooglePurchaseOwnership(String provider, String purchaseTokenHash, String ownerAccountHash,
                                   String linkedTokenHash, GooglePurchaseOwnershipStatus status,
                                   Instant firstAssociatedAt, Instant lastVerifiedAt) {
        this.id = UUID.randomUUID();
        this.provider = provider != null ? provider : "GOOGLE_PLAY";
        this.purchaseTokenHash = purchaseTokenHash;
        this.ownerAccountHash = ownerAccountHash;
        this.linkedTokenHash = linkedTokenHash;
        this.status = status != null ? status : GooglePurchaseOwnershipStatus.ACTIVE;
        this.firstAssociatedAt = firstAssociatedAt != null ? firstAssociatedAt : Instant.now();
        this.lastVerifiedAt = lastVerifiedAt != null ? lastVerifiedAt : Instant.now();
    }

    @PrePersist
    public void prePersist() {
        if (this.id == null) {
            this.id = UUID.randomUUID();
        }
        Instant now = Instant.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        if (this.updatedAt == null) {
            this.updatedAt = now;
        }
        if (this.firstAssociatedAt == null) {
            this.firstAssociatedAt = now;
        }
        if (this.lastVerifiedAt == null) {
            this.lastVerifiedAt = now;
        }
    }

    @PreUpdate
    public void preUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getPurchaseTokenHash() {
        return purchaseTokenHash;
    }

    public void setPurchaseTokenHash(String purchaseTokenHash) {
        this.purchaseTokenHash = purchaseTokenHash;
    }

    public String getOwnerAccountHash() {
        return ownerAccountHash;
    }

    public void setOwnerAccountHash(String ownerAccountHash) {
        this.ownerAccountHash = ownerAccountHash;
    }

    public String getLinkedTokenHash() {
        return linkedTokenHash;
    }

    public void setLinkedTokenHash(String linkedTokenHash) {
        this.linkedTokenHash = linkedTokenHash;
    }

    public GooglePurchaseOwnershipStatus getStatus() {
        return status;
    }

    public void setStatus(GooglePurchaseOwnershipStatus status) {
        this.status = status;
    }

    public Instant getFirstAssociatedAt() {
        return firstAssociatedAt;
    }

    public void setFirstAssociatedAt(Instant firstAssociatedAt) {
        this.firstAssociatedAt = firstAssociatedAt;
    }

    public Instant getLastVerifiedAt() {
        return lastVerifiedAt;
    }

    public void setLastVerifiedAt(Instant lastVerifiedAt) {
        this.lastVerifiedAt = lastVerifiedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
