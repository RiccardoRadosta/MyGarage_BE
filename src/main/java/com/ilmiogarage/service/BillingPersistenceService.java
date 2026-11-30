package com.ilmiogarage.service;

import com.ilmiogarage.exception.PurchaseAlreadyClaimedException;
import com.ilmiogarage.model.entity.GooglePurchaseOwnership;
import com.ilmiogarage.model.entity.User;
import com.ilmiogarage.model.entity.UserSubscription;
import com.ilmiogarage.model.enums.GooglePurchaseOwnershipStatus;
import com.ilmiogarage.model.enums.SubscriptionStatus;
import com.ilmiogarage.repository.GooglePurchaseOwnershipRepository;
import com.ilmiogarage.repository.UserRepository;
import com.ilmiogarage.repository.UserSubscriptionRepository;
import com.ilmiogarage.security.BillingSecurityService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
public class BillingPersistenceService {

    private static final Logger log = LoggerFactory.getLogger(BillingPersistenceService.class);

    public record EntitlementPersistenceResult(
            UUID subscriptionId,
            boolean needsAcknowledge
    ) {}

    private final GooglePurchaseOwnershipRepository googlePurchaseOwnershipRepository;
    private final UserSubscriptionRepository userSubscriptionRepository;
    private final UserRepository userRepository;
    private final BillingSecurityService billingSecurityService;

    public BillingPersistenceService(
            GooglePurchaseOwnershipRepository googlePurchaseOwnershipRepository,
            UserSubscriptionRepository userSubscriptionRepository,
            UserRepository userRepository,
            BillingSecurityService billingSecurityService) {
        this.googlePurchaseOwnershipRepository = googlePurchaseOwnershipRepository;
        this.userSubscriptionRepository = userSubscriptionRepository;
        this.userRepository = userRepository;
        this.billingSecurityService = billingSecurityService;
    }

    /**
     * Persiste atomicamente l'ownership permanente e l'abbonamento dell'utente.
     * Questa transazione viene chiusa e confermata a DB prima di invocare chiamate di rete esterne.
     */
    @Transactional
    public EntitlementPersistenceResult persistEntitlementAndOwnership(
            UUID userId,
            String purchaseToken,
            String tokenHash,
            String currentOwnerHash,
            String linkedTokenHash,
            String productId,
            SubscriptionStatus mappedStatus,
            Instant startsAt,
            Instant expiresAt,
            boolean autoRenewing,
            boolean isAlreadyAcknowledgedByGoogle,
            boolean requiresReKeying) {

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalStateException("Utente non trovato per l'associazione abbonamento: " + userId));

        try {
            // 1. Gestione del token precedente se presente (Upgrade/Downgrade/Sostituzione)
            if (linkedTokenHash != null && !linkedTokenHash.isBlank()) {
                Optional<GooglePurchaseOwnership> predOpt = googlePurchaseOwnershipRepository
                        .findByProviderAndPurchaseTokenHash("GOOGLE_PLAY", linkedTokenHash);
                predOpt.ifPresent(pred -> {
                    pred.setStatus(GooglePurchaseOwnershipStatus.SUPERSEDED);
                    pred.setLastVerifiedAt(Instant.now());
                    googlePurchaseOwnershipRepository.saveAndFlush(pred);
                    log.info("Token precedente marcato come SUPERSEDED (linkedHash: {})", linkedTokenHash);
                });
            }

            // 2. Gestione o Creazione dell'Ownership permanente
            Optional<GooglePurchaseOwnership> existingOwnershipOpt = googlePurchaseOwnershipRepository
                    .findByProviderAndPurchaseTokenHash("GOOGLE_PLAY", tokenHash);

            GooglePurchaseOwnership ownership;
            if (existingOwnershipOpt.isPresent()) {
                ownership = existingOwnershipOpt.get();
                ownership.setLastVerifiedAt(Instant.now());
                ownership.setStatus(GooglePurchaseOwnershipStatus.ACTIVE);
                if (requiresReKeying) {
                    ownership.setOwnerAccountHash(currentOwnerHash);
                    log.info("Eseguito lazy re-keying dell'ownership per il tokenHash: {}", tokenHash);
                }
            } else {
                ownership = new GooglePurchaseOwnership(
                        "GOOGLE_PLAY",
                        tokenHash,
                        currentOwnerHash,
                        linkedTokenHash,
                        GooglePurchaseOwnershipStatus.ACTIVE,
                        Instant.now(),
                        Instant.now()
                );
            }
            googlePurchaseOwnershipRepository.saveAndFlush(ownership);

            // 3. Gestione o Creazione della UserSubscription runtime
            Optional<UserSubscription> existingSubOpt = userSubscriptionRepository
                    .findByProviderAndPurchaseToken("GOOGLE_PLAY", purchaseToken);

            UserSubscription subscription;
            if (existingSubOpt.isPresent()) {
                subscription = existingSubOpt.get();
                subscription.setStatus(mappedStatus);
                subscription.setStartsAt(startsAt);
                subscription.setExpiresAt(expiresAt);
                subscription.setAutoRenewing(autoRenewing);
                subscription.setPurchaseTokenHash(tokenHash);
                subscription.setLinkedTokenHash(linkedTokenHash);
                if (isAlreadyAcknowledgedByGoogle) {
                    subscription.setAcknowledged(true);
                }
            } else {
                // Controlla se l'utente ha una sottoscrizione precedente da aggiornare
                Optional<UserSubscription> userActiveSubOpt = userSubscriptionRepository
                        .findFirstByUserIdAndProviderOrderByCreatedAtDesc(userId, "GOOGLE_PLAY");

                if (userActiveSubOpt.isPresent() && linkedTokenHash != null) {
                    subscription = userActiveSubOpt.get();
                    subscription.setPurchaseToken(purchaseToken);
                    subscription.setPurchaseTokenHash(tokenHash);
                    subscription.setLinkedTokenHash(linkedTokenHash);
                    subscription.setStatus(mappedStatus);
                    subscription.setProductId(productId);
                    subscription.setStartsAt(startsAt);
                    subscription.setExpiresAt(expiresAt);
                    subscription.setAutoRenewing(autoRenewing);
                    subscription.setAcknowledged(isAlreadyAcknowledgedByGoogle);
                } else {
                    subscription = new UserSubscription(
                            user,
                            "GOOGLE_PLAY",
                            productId,
                            purchaseToken,
                            null,
                            mappedStatus,
                            startsAt,
                            expiresAt,
                            autoRenewing
                    );
                    subscription.setPurchaseTokenHash(tokenHash);
                    subscription.setLinkedTokenHash(linkedTokenHash);
                    subscription.setAcknowledged(isAlreadyAcknowledgedByGoogle);
                }
            }

            UserSubscription savedSub = userSubscriptionRepository.saveAndFlush(subscription);

            boolean needsAcknowledge = !savedSub.isAcknowledged() && !isAlreadyAcknowledgedByGoogle;
            return new EntitlementPersistenceResult(savedSub.getId(), needsAcknowledge);

        } catch (DataIntegrityViolationException ex) {
            log.warn("Collisione concorrente durante la persistenza dell'ownership/abbonamento per tokenHash {}: {}",
                    tokenHash, ex.getMessage());
            // Recupero dell'ownership per verifica di titolarità in concorrenza
            Optional<GooglePurchaseOwnership> concurrentOwnership = googlePurchaseOwnershipRepository
                    .findByProviderAndPurchaseTokenHash("GOOGLE_PLAY", tokenHash);
            if (concurrentOwnership.isPresent()) {
                BillingSecurityService.HmacVerificationResult verify = billingSecurityService
                        .verifyOwner(userId, concurrentOwnership.get().getOwnerAccountHash());
                if (!verify.matched()) {
                    throw new PurchaseAlreadyClaimedException("Questo acquisto Google Play è già stato associato a un altro account.");
                }
                Optional<UserSubscription> existingSub = userSubscriptionRepository
                        .findByProviderAndPurchaseToken("GOOGLE_PLAY", purchaseToken);
                if (existingSub.isPresent()) {
                    boolean needsAck = !existingSub.get().isAcknowledged() && !isAlreadyAcknowledgedByGoogle;
                    return new EntitlementPersistenceResult(existingSub.get().getId(), needsAck);
                }
            }
            throw ex;
        }
    }

    /**
     * Aggiorna lo stato di acknowledge a true a valle della conferma positiva da parte di Google Play.
     */
    @Transactional
    public void markSubscriptionAcknowledged(UUID subscriptionId) {
        if (subscriptionId == null) {
            return;
        }
        userSubscriptionRepository.findById(subscriptionId).ifPresent(sub -> {
            sub.setAcknowledged(true);
            userSubscriptionRepository.saveAndFlush(sub);
            log.info("Abbonamento {} aggiornato con acknowledged=true a DB.", subscriptionId);
        });
    }
}
