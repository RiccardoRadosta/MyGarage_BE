package com.ilmiogarage.repository;

import com.ilmiogarage.model.entity.GooglePurchaseOwnership;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface GooglePurchaseOwnershipRepository extends JpaRepository<GooglePurchaseOwnership, UUID> {

    Optional<GooglePurchaseOwnership> findByProviderAndPurchaseTokenHash(String provider, String purchaseTokenHash);

    Optional<GooglePurchaseOwnership> findByPurchaseTokenHash(String purchaseTokenHash);

    boolean existsByProviderAndPurchaseTokenHash(String provider, String purchaseTokenHash);

    boolean existsByPurchaseTokenHash(String purchaseTokenHash);

    Optional<GooglePurchaseOwnership> findByProviderAndLinkedTokenHash(String provider, String linkedTokenHash);

    Optional<GooglePurchaseOwnership> findByLinkedTokenHash(String linkedTokenHash);

    List<GooglePurchaseOwnership> findByOwnerAccountHashOrderByCreatedAtDesc(String ownerAccountHash);
}
