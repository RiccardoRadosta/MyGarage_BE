package com.ilmiogarage.service;

import com.google.api.services.androidpublisher.model.ExternalAccountIdentifiers;
import com.google.api.services.androidpublisher.model.SubscriptionPurchaseLineItem;
import com.google.api.services.androidpublisher.model.SubscriptionPurchaseV2;
import com.ilmiogarage.client.google.GooglePlayApiClient;
import com.ilmiogarage.config.BillingProperties;
import com.ilmiogarage.dto.subscription.UserPlanInfo;
import com.ilmiogarage.exception.*;
import com.ilmiogarage.model.entity.GooglePurchaseOwnership;
import com.ilmiogarage.model.enums.SubscriptionStatus;
import com.ilmiogarage.repository.GooglePurchaseOwnershipRepository;
import com.ilmiogarage.security.BillingSecurityService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class GooglePlayBillingService {

    private static final Logger log = LoggerFactory.getLogger(GooglePlayBillingService.class);

    private final GooglePlayApiClient googlePlayApiClient;
    private final BillingSecurityService billingSecurityService;
    private final BillingProperties billingProperties;
    private final GooglePurchaseOwnershipRepository googlePurchaseOwnershipRepository;
    private final BillingPersistenceService billingPersistenceService;
    private final SubscriptionService subscriptionService;

    public GooglePlayBillingService(
            GooglePlayApiClient googlePlayApiClient,
            BillingSecurityService billingSecurityService,
            BillingProperties billingProperties,
            GooglePurchaseOwnershipRepository googlePurchaseOwnershipRepository,
            BillingPersistenceService billingPersistenceService,
            SubscriptionService subscriptionService) {
        this.googlePlayApiClient = googlePlayApiClient;
        this.billingSecurityService = billingSecurityService;
        this.billingProperties = billingProperties;
        this.googlePurchaseOwnershipRepository = googlePurchaseOwnershipRepository;
        this.billingPersistenceService = billingPersistenceService;
        this.subscriptionService = subscriptionService;
    }

    /**
     * Verifica e attiva un acquisto Google Play Billing per l'utente autenticato.
     * Segue rigorosamente la sequenza:
     * 1. Validazione input e configurazione.
     * 2. Chiamata a Google Play Subscriptions v2 API.
     * 3. Validazione di package name, product ID e stato dell'abbonamento.
     * 4. Controlli antifrode su ownership, linkedPurchaseToken e obfuscatedAccountId.
     * 5. Persistenza atomica a DB dell'ownership e della subscription (Transazione 1 completata e chiusa).
     * 6. Esecuzione dell'acknowledge Google Play fuori da transazione DB (se necessario).
     * 7. Aggiornamento del flag acknowledged a DB (Transazione 2).
     * 8. Restituzione del DTO UserPlanInfo aggiornato.
     */
    public UserPlanInfo verifyPurchase(UUID userId, String purchaseToken) {
        if (userId == null) {
            throw new UnauthorizedException("Utente non autenticato.");
        }
        if (purchaseToken == null || purchaseToken.isBlank()) {
            throw new InvalidPurchaseTokenException("Il purchase token non può essere nullo o vuoto.");
        }
        if (!billingSecurityService.isHmacConfigured()) {
            log.error("Tentativo di verifica acquisto ma la chiave HMAC non è configurata (app.billing.account-hmac-secret).");
            throw new GooglePlayVerificationException("Il servizio di verifica acquisti non è attualmente attivo.");
        }

        String packageName = billingProperties.getGoogle().getPackageName();
        String expectedProductId = billingProperties.getGoogle().getProductId();

        String tokenHash = billingSecurityService.hashPurchaseToken(purchaseToken);
        String currentOwnerHash = billingSecurityService.computeOwnerAccountHash(userId);

        // 1. Chiamata a Google Play Developer API (Subscriptions v2)
        SubscriptionPurchaseV2 googlePurchase = googlePlayApiClient.getSubscriptionPurchaseV2(packageName, purchaseToken);
        if (googlePurchase == null) {
            throw new GooglePlayVerificationException("Risposta nulla ricevuta da Google Play Developer API.");
        }

        // 2. Controllo lineItems e corrispondenza del Product ID
        List<SubscriptionPurchaseLineItem> lineItems = googlePurchase.getLineItems();
        if (lineItems == null || lineItems.isEmpty()) {
            throw new PurchaseTokenMismatchException("Nessun articolo di abbonamento presente nella risposta Google Play.");
        }

        SubscriptionPurchaseLineItem matchingItem = lineItems.stream()
                .filter(item -> expectedProductId.equalsIgnoreCase(item.getProductId()))
                .findFirst()
                .orElseThrow(() -> new PurchaseTokenMismatchException(
                        "Il prodotto dell'abbonamento Google Play non corrisponde al prodotto configurato: " + expectedProductId
                ));

        // 3. Controllo stato dell'acquisto su Google Play
        String googleState = googlePurchase.getSubscriptionState();
        if ("SUBSCRIPTION_STATE_PENDING".equalsIgnoreCase(googleState)
                || "SUBSCRIPTION_STATE_PENDING_PURCHASE_CANCELED".equalsIgnoreCase(googleState)) {
            log.warn("Acquisto rifiutato: lo stato di Google Play è {}", googleState);
            throw new PendingPurchaseException("L'acquisto è in attesa di completamento del pagamento su Google Play.");
        }

        SubscriptionStatus mappedStatus = mapGoogleState(googleState);
        Instant expiresAt = Instant.parse(matchingItem.getExpiryTime());
        Instant startsAt = googlePurchase.getStartTime() != null
                ? Instant.parse(googlePurchase.getStartTime())
                : Instant.now();
        boolean autoRenewing = matchingItem.getAutoRenewingPlan() != null
                && Boolean.TRUE.equals(matchingItem.getAutoRenewingPlan().getAutoRenewEnabled());

        String linkedPurchaseToken = googlePurchase.getLinkedPurchaseToken();
        String linkedTokenHash = (linkedPurchaseToken != null && !linkedPurchaseToken.isBlank())
                ? billingSecurityService.hashPurchaseToken(linkedPurchaseToken)
                : null;

        String googleAckState = googlePurchase.getAcknowledgementState();
        boolean isAlreadyAcknowledgedByGoogle = "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED".equalsIgnoreCase(googleAckState);

        // 4. Verifica identificativo account esterno restituito da Google (se presente)
        ExternalAccountIdentifiers externalIds = googlePurchase.getExternalAccountIdentifiers();
        String googleObfuscatedId = (externalIds != null && externalIds.getObfuscatedExternalAccountId() != null)
                ? externalIds.getObfuscatedExternalAccountId().trim()
                : null;

        if (googleObfuscatedId != null && !googleObfuscatedId.isBlank()) {
            BillingSecurityService.HmacVerificationResult obfuscatedCheck = billingSecurityService
                    .verifyOwner(userId, googleObfuscatedId);
            if (!obfuscatedCheck.matched()) {
                log.warn("Mismatch tra obfuscatedAccountId Google ({}) e l'utente chiamante", googleObfuscatedId);
                throw new PurchaseAlreadyClaimedException("L'acquisto Google Play appartiene a un altro account utente.");
            }
        }

        // 5. Controlli Antifrode e Ownership Chain permanente
        Optional<GooglePurchaseOwnership> existingOwnershipOpt = googlePurchaseOwnershipRepository
                .findByProviderAndPurchaseTokenHash("GOOGLE_PLAY", tokenHash);

        boolean requiresReKeying = false;

        if (existingOwnershipOpt.isPresent()) {
            // Scenario A: Il token nuovo esiste già a DB
            GooglePurchaseOwnership existing = existingOwnershipOpt.get();
            BillingSecurityService.HmacVerificationResult verify = billingSecurityService
                    .verifyOwner(userId, existing.getOwnerAccountHash());
            if (!verify.matched()) {
                log.warn("Token {} già associato a un altro account nel registro ownership.", tokenHash);
                throw new PurchaseAlreadyClaimedException("Questo acquisto Google Play è già stato associato a un altro account.");
            }
            requiresReKeying = verify.requiresReKeying();
        } else {
            // Il token è nuovo nel nostro DB: verifichiamo la catena linkedToken o il primo acquisto
            if (linkedTokenHash != null) {
                // Scenario B: Token collegato a un token precedente
                Optional<GooglePurchaseOwnership> predOpt = googlePurchaseOwnershipRepository
                        .findByProviderAndPurchaseTokenHash("GOOGLE_PLAY", linkedTokenHash);

                if (predOpt.isPresent()) {
                    // Il token precedente esiste a DB: deve appartenere tassativamente allo stesso utente
                    BillingSecurityService.HmacVerificationResult predVerify = billingSecurityService
                            .verifyOwner(userId, predOpt.get().getOwnerAccountHash());
                    if (!predVerify.matched()) {
                        log.warn("Tentativo di dirottamento abbonamento: token precedente {} appartiene a un altro account.",
                                linkedTokenHash);
                        throw new PurchaseAlreadyClaimedException(
                                "L'abbonamento precedente collegato appartiene a un altro account."
                        );
                    }
                } else {
                    // Scenario C: Il token precedente non esiste a DB
                    if (googleObfuscatedId == null || !billingSecurityService.verifyOwner(userId, googleObfuscatedId).matched()) {
                        log.warn("Token precedente sconosciuto e identificativo account non presente o non valido.");
                        throw new PurchaseAlreadyClaimedException(
                                "Token precedente non trovato a DB e identificativo account non verificabile."
                        );
                    }
                }
            } else {
                // Scenario D: Primo acquisto senza linkedPurchaseToken
                if (googleObfuscatedId == null || !billingSecurityService.verifyOwner(userId, googleObfuscatedId).matched()) {
                    log.warn("Primo acquisto: identificativo account Google assente o non corrispondente.");
                    throw new PurchaseTokenMismatchException(
                            "Identificativo account Google non presente o non corrispondente all'utente autenticato."
                    );
                }
            }
        }

        // 6. Persistenza atomica dell'entitlement e dell'ownership (Transazione 1 completata e chiusa)
        BillingPersistenceService.EntitlementPersistenceResult persistenceResult = billingPersistenceService
                .persistEntitlementAndOwnership(
                        userId,
                        purchaseToken,
                        tokenHash,
                        currentOwnerHash,
                        linkedTokenHash,
                        expectedProductId,
                        mappedStatus,
                        startsAt,
                        expiresAt,
                        autoRenewing,
                        isAlreadyAcknowledgedByGoogle,
                        requiresReKeying
                );

        // 7. Chiamata Acknowledge a Google Play (FUORI dalla transazione DB)
        if (persistenceResult.needsAcknowledge()) {
            try {
                googlePlayApiClient.acknowledgeSubscription(packageName, expectedProductId, purchaseToken);
                billingPersistenceService.markSubscriptionAcknowledged(persistenceResult.subscriptionId());
            } catch (Exception ex) {
                log.error("Acknowledge fallito verso Google Play per subscription {}: {}",
                        persistenceResult.subscriptionId(), ex.getMessage());
                // Non cancelliamo l'entitlement persistito, ma segnaliamo errore per consentire il retry del client
                throw new GooglePlayVerificationException(
                        "L'abbonamento è stato registrato ma la conferma (acknowledge) con Google Play non è riuscita. Riprovare l'operazione."
                );
            }
        }

        // 8. Ritorno dello stato aggiornato del piano dell'utente
        return subscriptionService.getUserPlanInfo(userId);
    }

    private SubscriptionStatus mapGoogleState(String googleState) {
        if (googleState == null) {
            return SubscriptionStatus.EXPIRED;
        }
        return switch (googleState) {
            case "SUBSCRIPTION_STATE_ACTIVE" -> SubscriptionStatus.ACTIVE;
            case "SUBSCRIPTION_STATE_IN_GRACE_PERIOD" -> SubscriptionStatus.IN_GRACE_PERIOD;
            case "SUBSCRIPTION_STATE_CANCELED" -> SubscriptionStatus.CANCELED;
            case "SUBSCRIPTION_STATE_ON_HOLD" -> SubscriptionStatus.ON_HOLD;
            case "SUBSCRIPTION_STATE_PAUSED" -> SubscriptionStatus.PAUSED;
            case "SUBSCRIPTION_STATE_EXPIRED" -> SubscriptionStatus.EXPIRED;
            default -> SubscriptionStatus.EXPIRED;
        };
    }
}
