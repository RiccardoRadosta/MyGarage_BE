package com.ilmiogarage.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.api.services.androidpublisher.model.*;
import com.ilmiogarage.client.google.GooglePlayApiClient;
import com.ilmiogarage.dto.auth.RegisterRequest;
import com.ilmiogarage.dto.billing.GooglePurchaseVerificationRequest;
import com.ilmiogarage.exception.GooglePlayVerificationException;
import com.ilmiogarage.exception.InvalidPurchaseTokenException;
import com.ilmiogarage.model.entity.GooglePurchaseOwnership;
import com.ilmiogarage.model.entity.PremiumGrant;
import com.ilmiogarage.model.entity.User;
import com.ilmiogarage.model.entity.UserSubscription;
import com.ilmiogarage.model.enums.GooglePurchaseOwnershipStatus;
import com.ilmiogarage.model.enums.GrantType;
import com.ilmiogarage.model.enums.SubscriptionStatus;
import com.ilmiogarage.model.enums.SubscriptionTier;
import com.ilmiogarage.repository.GooglePurchaseOwnershipRepository;
import com.ilmiogarage.repository.PremiumGrantRepository;
import com.ilmiogarage.repository.UserRepository;
import com.ilmiogarage.repository.UserSubscriptionRepository;
import com.ilmiogarage.security.BillingSecurityService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class GooglePlayBillingVerificationIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private GooglePurchaseOwnershipRepository googlePurchaseOwnershipRepository;

    @Autowired
    private UserSubscriptionRepository userSubscriptionRepository;

    @Autowired
    private PremiumGrantRepository premiumGrantRepository;

    @Autowired
    private BillingSecurityService billingSecurityService;

    @MockBean
    private GooglePlayApiClient googlePlayApiClient;

    private record AuthContext(String token, UUID userId) {}

    private AuthContext registerUser(String name, String email) throws Exception {
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterRequest(name, email, "Password123!", true, true, "1.0", "1.0"))))
                .andExpect(status().isCreated())
                .andReturn();

        String token = objectMapper.readTree(reg.getResponse().getContentAsString()).get("accessToken").asText();
        String userIdStr = objectMapper.readTree(reg.getResponse().getContentAsString()).get("user").get("id").asText();
        return new AuthContext(token, UUID.fromString(userIdStr));
    }

    private SubscriptionPurchaseV2 buildGooglePurchase(
            String state,
            String productId,
            Instant expiryTime,
            String linkedPurchaseToken,
            String obfuscatedAccountId,
            boolean isAcknowledged) {

        SubscriptionPurchaseV2 purchase = new SubscriptionPurchaseV2();
        purchase.setSubscriptionState(state);
        purchase.setStartTime(Instant.now().minus(2, ChronoUnit.DAYS).toString());
        purchase.setLinkedPurchaseToken(linkedPurchaseToken);
        purchase.setAcknowledgementState(isAcknowledged
                ? "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED"
                : "ACKNOWLEDGEMENT_STATE_PENDING_ACKNOWLEDGE");

        SubscriptionPurchaseLineItem item = new SubscriptionPurchaseLineItem();
        item.setProductId(productId);
        item.setExpiryTime(expiryTime.toString());
        AutoRenewingPlan autoRenewingPlan = new AutoRenewingPlan();
        autoRenewingPlan.setAutoRenewEnabled(true);
        item.setAutoRenewingPlan(autoRenewingPlan);
        purchase.setLineItems(List.of(item));

        if (obfuscatedAccountId != null) {
            ExternalAccountIdentifiers extIds = new ExternalAccountIdentifiers();
            extIds.setObfuscatedExternalAccountId(obfuscatedAccountId);
            purchase.setExternalAccountIdentifiers(extIds);
        }

        return purchase;
    }

    @Test
    @DisplayName("1. GET /api/v1/users/me/plan include obfuscatedAccountId di esattamente 64 caratteri")
    void getUserPlan_includesObfuscatedAccountId() throws Exception {
        AuthContext auth = registerUser("Mario Rossi", "mario.obf@example.com");

        MvcResult res = mockMvc.perform(get("/api/v1/users/me/plan")
                        .header("Authorization", "Bearer " + auth.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tier").value("FREE"))
                .andExpect(jsonPath("$.obfuscatedAccountId").isString())
                .andReturn();

        String obfId = objectMapper.readTree(res.getResponse().getContentAsString()).get("obfuscatedAccountId").asText();
        assertThat(obfId).hasSize(64);
    }

    @Test
    @DisplayName("2. Verifica acquisto nominale: primo acquisto ACTIVE con acknowledge eseguito con successo")
    void verifyPurchase_nominalFlow_success() throws Exception {
        AuthContext auth = registerUser("Luigi Verdi", "luigi.verdi@example.com");
        String purchaseToken = "google_token_nominal_123";
        String obfuscatedId = billingSecurityService.computeOwnerAccountHash(auth.userId());
        Instant expiresAt = Instant.now().plus(30, ChronoUnit.DAYS);

        SubscriptionPurchaseV2 googleResponse = buildGooglePurchase(
                "SUBSCRIPTION_STATE_ACTIVE",
                "mygarage_premium_monthly",
                expiresAt,
                null,
                obfuscatedId,
                false // Richiede acknowledge
        );

        when(googlePlayApiClient.getSubscriptionPurchaseV2(eq("it.sailstudio.mygarage"), eq(purchaseToken)))
                .thenReturn(googleResponse);

        mockMvc.perform(post("/api/v1/billing/google/verify")
                        .header("Authorization", "Bearer " + auth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GooglePurchaseVerificationRequest(purchaseToken))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tier").value("PREMIUM"))
                .andExpect(jsonPath("$.isPremium").value(true))
                .andExpect(jsonPath("$.origin").value("GOOGLE_PLAY"))
                .andExpect(jsonPath("$.subscriptionStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.productId").value("mygarage_premium_monthly"));

        // Verifica che acknowledge sia stato invocato verso Google
        verify(googlePlayApiClient, times(1))
                .acknowledgeSubscription("it.sailstudio.mygarage", "mygarage_premium_monthly", purchaseToken);

        // Verifica persistenza a DB
        String tokenHash = billingSecurityService.hashPurchaseToken(purchaseToken);
        Optional<GooglePurchaseOwnership> ownership = googlePurchaseOwnershipRepository
                .findByProviderAndPurchaseTokenHash("GOOGLE_PLAY", tokenHash);
        assertThat(ownership).isPresent();
        assertThat(ownership.get().getStatus()).isEqualTo(GooglePurchaseOwnershipStatus.ACTIVE);
        assertThat(ownership.get().getOwnerAccountHash()).isEqualTo(obfuscatedId);

        Optional<UserSubscription> sub = userSubscriptionRepository
                .findByProviderAndPurchaseTokenHash("GOOGLE_PLAY", tokenHash);
        assertThat(sub).isPresent();
        assertThat(sub.get().isAcknowledged()).isTrue();
        assertThat(sub.get().getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    }

    @Test
    @DisplayName("3. Idempotenza: retry dello stesso token da parte dello stesso utente non duplica né fallisce")
    void verifyPurchase_sameUserRetry_idempotent() throws Exception {
        AuthContext auth = registerUser("Carla Neri", "carla.neri@example.com");
        String purchaseToken = "google_token_retry_test";
        String obfuscatedId = billingSecurityService.computeOwnerAccountHash(auth.userId());
        Instant expiresAt = Instant.now().plus(30, ChronoUnit.DAYS);

        SubscriptionPurchaseV2 googleResponse = buildGooglePurchase(
                "SUBSCRIPTION_STATE_ACTIVE", "mygarage_premium_monthly", expiresAt, null, obfuscatedId, true
        );

        when(googlePlayApiClient.getSubscriptionPurchaseV2(eq("it.sailstudio.mygarage"), eq(purchaseToken)))
                .thenReturn(googleResponse);

        // Prima chiamata
        mockMvc.perform(post("/api/v1/billing/google/verify")
                        .header("Authorization", "Bearer " + auth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GooglePurchaseVerificationRequest(purchaseToken))))
                .andExpect(status().isOk());

        // Seconda chiamata identica (retry)
        mockMvc.perform(post("/api/v1/billing/google/verify")
                        .header("Authorization", "Bearer " + auth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GooglePurchaseVerificationRequest(purchaseToken))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isPremium").value(true));

        // Poiché già acknowledged, acknowledge non deve essere chiamato
        verify(googlePlayApiClient, never())
                .acknowledgeSubscription(anyString(), anyString(), anyString());

        // Una sola riga presente a DB
        List<GooglePurchaseOwnership> ownerships = googlePurchaseOwnershipRepository
                .findByOwnerAccountHashOrderByCreatedAtDesc(obfuscatedId);
        assertThat(ownerships).hasSize(1);
    }

    @Test
    @DisplayName("4. Antifrode: lo stesso token presentato da un secondo account diverso viene respinto con 409 Conflict")
    void verifyPurchase_differentUser_rejectedWith409() throws Exception {
        AuthContext userA = registerUser("User A", "user.a@example.com");
        AuthContext userB = registerUser("User B", "user.b@example.com");
        String purchaseToken = "shared_token_fraud";
        String obfuscatedA = billingSecurityService.computeOwnerAccountHash(userA.userId());

        SubscriptionPurchaseV2 googleResponse = buildGooglePurchase(
                "SUBSCRIPTION_STATE_ACTIVE", "mygarage_premium_monthly", Instant.now().plus(20, ChronoUnit.DAYS),
                null, obfuscatedA, true
        );
        when(googlePlayApiClient.getSubscriptionPurchaseV2(eq("it.sailstudio.mygarage"), eq(purchaseToken)))
                .thenReturn(googleResponse);

        // User A associa il token
        mockMvc.perform(post("/api/v1/billing/google/verify")
                        .header("Authorization", "Bearer " + userA.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GooglePurchaseVerificationRequest(purchaseToken))))
                .andExpect(status().isOk());

        // User B tenta di associare lo stesso token
        mockMvc.perform(post("/api/v1/billing/google/verify")
                        .header("Authorization", "Bearer " + userB.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GooglePurchaseVerificationRequest(purchaseToken))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_ALREADY_CLAIMED"));
    }

    @Test
    @DisplayName("5. Token non valido su Google Play (HTTP 404): restituisce 400 Bad Request")
    void verifyPurchase_invalidTokenOnGoogle_returns400() throws Exception {
        AuthContext auth = registerUser("Test Fake", "test.fake@example.com");
        String fakeToken = "invalid_token_999";

        when(googlePlayApiClient.getSubscriptionPurchaseV2(eq("it.sailstudio.mygarage"), eq(fakeToken)))
                .thenThrow(new InvalidPurchaseTokenException("Purchase token non trovato su Google Play."));

        mockMvc.perform(post("/api/v1/billing/google/verify")
                        .header("Authorization", "Bearer " + auth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GooglePurchaseVerificationRequest(fakeToken))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PURCHASE_TOKEN"));
    }

    @Test
    @DisplayName("6. Product ID errato: acquisto rifiutato con 400 PURCHASE_TOKEN_MISMATCH")
    void verifyPurchase_wrongProductId_returns400Mismatch() throws Exception {
        AuthContext auth = registerUser("Test Product", "test.prod@example.com");
        String token = "wrong_product_token";
        String obfuscatedId = billingSecurityService.computeOwnerAccountHash(auth.userId());

        SubscriptionPurchaseV2 googleResponse = buildGooglePurchase(
                "SUBSCRIPTION_STATE_ACTIVE", "other_unknown_sku", Instant.now().plus(10, ChronoUnit.DAYS),
                null, obfuscatedId, true
        );
        when(googlePlayApiClient.getSubscriptionPurchaseV2(eq("it.sailstudio.mygarage"), eq(token)))
                .thenReturn(googleResponse);

        mockMvc.perform(post("/api/v1/billing/google/verify")
                        .header("Authorization", "Bearer " + auth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GooglePurchaseVerificationRequest(token))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PURCHASE_TOKEN_MISMATCH"));
    }

    @Test
    @DisplayName("7. LineItems multipli: riconosce correttamente il prodotto desiderato anche se non in prima posizione")
    void verifyPurchase_multipleLineItems_findsCorrectSku() throws Exception {
        AuthContext auth = registerUser("Multi Item User", "multi.item@example.com");
        String token = "multi_item_token";
        String obfuscatedId = billingSecurityService.computeOwnerAccountHash(auth.userId());

        SubscriptionPurchaseV2 purchase = new SubscriptionPurchaseV2();
        purchase.setSubscriptionState("SUBSCRIPTION_STATE_ACTIVE");
        purchase.setStartTime(Instant.now().minus(1, ChronoUnit.DAYS).toString());
        purchase.setAcknowledgementState("ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED");

        SubscriptionPurchaseLineItem dummyItem = new SubscriptionPurchaseLineItem();
        dummyItem.setProductId("addon_feature_pack");
        dummyItem.setExpiryTime(Instant.now().plus(5, ChronoUnit.DAYS).toString());

        SubscriptionPurchaseLineItem targetItem = new SubscriptionPurchaseLineItem();
        targetItem.setProductId("mygarage_premium_monthly");
        targetItem.setExpiryTime(Instant.now().plus(30, ChronoUnit.DAYS).toString());

        purchase.setLineItems(List.of(dummyItem, targetItem));

        ExternalAccountIdentifiers extIds = new ExternalAccountIdentifiers();
        extIds.setObfuscatedExternalAccountId(obfuscatedId);
        purchase.setExternalAccountIdentifiers(extIds);

        when(googlePlayApiClient.getSubscriptionPurchaseV2(eq("it.sailstudio.mygarage"), eq(token)))
                .thenReturn(purchase);

        mockMvc.perform(post("/api/v1/billing/google/verify")
                        .header("Authorization", "Bearer " + auth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GooglePurchaseVerificationRequest(token))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productId").value("mygarage_premium_monthly"))
                .andExpect(jsonPath("$.isPremium").value(true));
    }

    @Test
    @DisplayName("8. Acquisto in stato PENDING: rifiutato senza concedere Premium né fare acknowledge")
    void verifyPurchase_pendingState_rejectedWith400() throws Exception {
        AuthContext auth = registerUser("Pending User", "pending@example.com");
        String token = "token_pending_cash";
        String obfuscatedId = billingSecurityService.computeOwnerAccountHash(auth.userId());

        SubscriptionPurchaseV2 googleResponse = buildGooglePurchase(
                "SUBSCRIPTION_STATE_PENDING", "mygarage_premium_monthly", Instant.now().plus(2, ChronoUnit.DAYS),
                null, obfuscatedId, false
        );
        when(googlePlayApiClient.getSubscriptionPurchaseV2(eq("it.sailstudio.mygarage"), eq(token)))
                .thenReturn(googleResponse);

        mockMvc.perform(post("/api/v1/billing/google/verify")
                        .header("Authorization", "Bearer " + auth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GooglePurchaseVerificationRequest(token))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PENDING_PURCHASE"));

        verify(googlePlayApiClient, never()).acknowledgeSubscription(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("9. Catena linkedPurchaseToken valida dello stesso utente: token precedente SUPERSEDED, nuovo ACTIVE")
    void verifyPurchase_linkedTokenSameUser_success() throws Exception {
        AuthContext auth = registerUser("Upgrade User", "upgrade@example.com");
        String oldToken = "old_token_base";
        String newToken = "new_token_upgraded";
        String obfuscatedId = billingSecurityService.computeOwnerAccountHash(auth.userId());

        // Registrazione primo token
        SubscriptionPurchaseV2 oldPurchase = buildGooglePurchase(
                "SUBSCRIPTION_STATE_ACTIVE", "mygarage_premium_monthly", Instant.now().plus(15, ChronoUnit.DAYS),
                null, obfuscatedId, true
        );
        when(googlePlayApiClient.getSubscriptionPurchaseV2(eq("it.sailstudio.mygarage"), eq(oldToken)))
                .thenReturn(oldPurchase);

        mockMvc.perform(post("/api/v1/billing/google/verify")
                        .header("Authorization", "Bearer " + auth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GooglePurchaseVerificationRequest(oldToken))))
                .andExpect(status().isOk());

        // Arriva il nuovo token collegato
        SubscriptionPurchaseV2 newPurchase = buildGooglePurchase(
                "SUBSCRIPTION_STATE_ACTIVE", "mygarage_premium_monthly", Instant.now().plus(45, ChronoUnit.DAYS),
                oldToken, obfuscatedId, true
        );
        when(googlePlayApiClient.getSubscriptionPurchaseV2(eq("it.sailstudio.mygarage"), eq(newToken)))
                .thenReturn(newPurchase);

        mockMvc.perform(post("/api/v1/billing/google/verify")
                        .header("Authorization", "Bearer " + auth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GooglePurchaseVerificationRequest(newToken))))
                .andExpect(status().isOk());

        String oldHash = billingSecurityService.hashPurchaseToken(oldToken);
        String newHash = billingSecurityService.hashPurchaseToken(newToken);

        Optional<GooglePurchaseOwnership> oldOwnership = googlePurchaseOwnershipRepository
                .findByProviderAndPurchaseTokenHash("GOOGLE_PLAY", oldHash);
        assertThat(oldOwnership).isPresent();
        assertThat(oldOwnership.get().getStatus()).isEqualTo(GooglePurchaseOwnershipStatus.SUPERSEDED);

        Optional<GooglePurchaseOwnership> newOwnership = googlePurchaseOwnershipRepository
                .findByProviderAndPurchaseTokenHash("GOOGLE_PLAY", newHash);
        assertThat(newOwnership).isPresent();
        assertThat(newOwnership.get().getStatus()).isEqualTo(GooglePurchaseOwnershipStatus.ACTIVE);
        assertThat(newOwnership.get().getLinkedTokenHash()).isEqualTo(oldHash);
    }

    @Test
    @DisplayName("10. Antifrode Catena: linkedPurchaseToken appartiene a un altro utente -> BLOCCO 409 Conflict")
    void verifyPurchase_linkedTokenBelongsToAnotherUser_hijackingBlocked() throws Exception {
        AuthContext legitimateUser = registerUser("Legit Owner", "legit@example.com");
        AuthContext attacker = registerUser("Attacker", "attacker@example.com");

        String legitToken = "legit_token_original";
        String attackerToken = "attacker_token_claiming_linked";

        String legitObfuscated = billingSecurityService.computeOwnerAccountHash(legitimateUser.userId());
        String attackerObfuscated = billingSecurityService.computeOwnerAccountHash(attacker.userId());

        // Legit User registra il token iniziale
        SubscriptionPurchaseV2 legitPurchase = buildGooglePurchase(
                "SUBSCRIPTION_STATE_ACTIVE", "mygarage_premium_monthly", Instant.now().plus(30, ChronoUnit.DAYS),
                null, legitObfuscated, true
        );
        when(googlePlayApiClient.getSubscriptionPurchaseV2(eq("it.sailstudio.mygarage"), eq(legitToken)))
                .thenReturn(legitPurchase);

        mockMvc.perform(post("/api/v1/billing/google/verify")
                        .header("Authorization", "Bearer " + legitimateUser.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GooglePurchaseVerificationRequest(legitToken))))
                .andExpect(status().isOk());

        // Attacker tenta di inviare un nuovo token dichiarando il linkedToken di Legit
        SubscriptionPurchaseV2 attackerPurchase = buildGooglePurchase(
                "SUBSCRIPTION_STATE_ACTIVE", "mygarage_premium_monthly", Instant.now().plus(30, ChronoUnit.DAYS),
                legitToken, attackerObfuscated, true
        );
        when(googlePlayApiClient.getSubscriptionPurchaseV2(eq("it.sailstudio.mygarage"), eq(attackerToken)))
                .thenReturn(attackerPurchase);

        mockMvc.perform(post("/api/v1/billing/google/verify")
                        .header("Authorization", "Bearer " + attacker.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GooglePurchaseVerificationRequest(attackerToken))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_ALREADY_CLAIMED"));

        // L'ownership di Legit non viene intaccata
        String legitHash = billingSecurityService.hashPurchaseToken(legitToken);
        Optional<GooglePurchaseOwnership> legitOwnership = googlePurchaseOwnershipRepository
                .findByProviderAndPurchaseTokenHash("GOOGLE_PLAY", legitHash);
        assertThat(legitOwnership).isPresent();
        assertThat(legitOwnership.get().getStatus()).isEqualTo(GooglePurchaseOwnershipStatus.ACTIVE);
    }

    @Test
    @DisplayName("11. Rotazione HMAC con Lazy Re-keying: hash creato con chiave storica viene aggiornato a chiave corrente")
    void hmacRotation_lazyReKeying_updatesStoredHash() throws Exception {
        AuthContext auth = registerUser("Rotation User", "rotation@example.com");
        String purchaseToken = "rotation_test_token";

        // Simuliamo un record preesistente salvato con una chiave precedente
        String oldKey = "historical-secret-key-1";
        BillingSecurityService multiKeySecurity = new BillingSecurityService(
                "current-secret-key",
                oldKey
        );
        String oldOwnerHash = multiKeySecurity.computeCandidateOwnerAccountHashes(auth.userId()).get(1);
        String tokenHash = multiKeySecurity.hashPurchaseToken(purchaseToken);

        GooglePurchaseOwnership oldRecord = new GooglePurchaseOwnership(
                "GOOGLE_PLAY", tokenHash, oldOwnerHash, null,
                GooglePurchaseOwnershipStatus.ACTIVE, Instant.now().minus(60, ChronoUnit.DAYS), Instant.now()
        );
        googlePurchaseOwnershipRepository.saveAndFlush(oldRecord);

        // Verifica che verifyOwner riconosca il match come storico con re-keying richiesto
        BillingSecurityService.HmacVerificationResult verifyResult = multiKeySecurity
                .verifyOwner(auth.userId(), oldOwnerHash);
        assertThat(verifyResult.matched()).isTrue();
        assertThat(verifyResult.requiresReKeying()).isTrue();

        // Verifica che la chiave corrente sia diversa
        String currentOwnerHash = multiKeySecurity.computeOwnerAccountHash(auth.userId());
        assertThat(currentOwnerHash).isNotEqualTo(oldOwnerHash);
    }

    @Test
    @DisplayName("12. Se acknowledge fallisce dopo la persistenza: subscription rimane a DB con acknowledged=false ed errore 502")
    void verifyPurchase_acknowledgeFailure_subscriptionPreservedForRetry() throws Exception {
        AuthContext auth = registerUser("Retry User", "retry.ack@example.com");
        String token = "token_ack_fails";
        String obfuscatedId = billingSecurityService.computeOwnerAccountHash(auth.userId());

        SubscriptionPurchaseV2 googleResponse = buildGooglePurchase(
                "SUBSCRIPTION_STATE_ACTIVE", "mygarage_premium_monthly", Instant.now().plus(25, ChronoUnit.DAYS),
                null, obfuscatedId, false
        );
        when(googlePlayApiClient.getSubscriptionPurchaseV2(eq("it.sailstudio.mygarage"), eq(token)))
                .thenReturn(googleResponse);

        // Simuliamo timeout o failure di rete su acknowledge
        doThrow(new GooglePlayVerificationException("Timeout di rete con Google Play"))
                .when(googlePlayApiClient)
                .acknowledgeSubscription(eq("it.sailstudio.mygarage"), eq("mygarage_premium_monthly"), eq(token));

        mockMvc.perform(post("/api/v1/billing/google/verify")
                        .header("Authorization", "Bearer " + auth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GooglePurchaseVerificationRequest(token))))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("GOOGLE_PLAY_VERIFICATION_FAILED"));

        // L'abbonamento a DB NON è andato perso: è salvato con acknowledged=false
        String tokenHash = billingSecurityService.hashPurchaseToken(token);
        Optional<UserSubscription> sub = userSubscriptionRepository
                .findByProviderAndPurchaseTokenHash("GOOGLE_PLAY", tokenHash);
        assertThat(sub).isPresent();
        assertThat(sub.get().isAcknowledged()).isFalse();

        // Al retry successivo acknowledge ha successo
        doNothing().when(googlePlayApiClient).acknowledgeSubscription(anyString(), anyString(), anyString());

        mockMvc.perform(post("/api/v1/billing/google/verify")
                        .header("Authorization", "Bearer " + auth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GooglePurchaseVerificationRequest(token))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isPremium").value(true));

        Optional<UserSubscription> updatedSub = userSubscriptionRepository
                .findByProviderAndPurchaseTokenHash("GOOGLE_PLAY", tokenHash);
        assertThat(updatedSub).isPresent();
        assertThat(updatedSub.get().isAcknowledged()).isTrue();
    }

    @Test
    @DisplayName("13. Stato CANCELED prima di expiresAt: mantiene il tier Premium fino alla scadenza")
    void verifyPurchase_canceledBeforeExpiresAt_maintainsPremium() throws Exception {
        AuthContext auth = registerUser("Canceled User", "canceled.user@example.com");
        String token = "token_canceled_active";
        String obfuscatedId = billingSecurityService.computeOwnerAccountHash(auth.userId());
        Instant futureExpiresAt = Instant.now().plus(10, ChronoUnit.DAYS);

        SubscriptionPurchaseV2 googleResponse = buildGooglePurchase(
                "SUBSCRIPTION_STATE_CANCELED", "mygarage_premium_monthly", futureExpiresAt,
                null, obfuscatedId, true
        );
        when(googlePlayApiClient.getSubscriptionPurchaseV2(eq("it.sailstudio.mygarage"), eq(token)))
                .thenReturn(googleResponse);

        mockMvc.perform(post("/api/v1/billing/google/verify")
                        .header("Authorization", "Bearer " + auth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GooglePurchaseVerificationRequest(token))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isPremium").value(true))
                .andExpect(jsonPath("$.subscriptionStatus").value("CANCELED"));
    }

    @Test
    @DisplayName("14. Stato ON_HOLD: piano Free senza Premium")
    void verifyPurchase_onHoldState_freeTier() throws Exception {
        AuthContext auth = registerUser("OnHold User", "onhold@example.com");
        String token = "token_on_hold";
        String obfuscatedId = billingSecurityService.computeOwnerAccountHash(auth.userId());

        SubscriptionPurchaseV2 googleResponse = buildGooglePurchase(
                "SUBSCRIPTION_STATE_ON_HOLD", "mygarage_premium_monthly", Instant.now().minus(1, ChronoUnit.DAYS),
                null, obfuscatedId, true
        );
        when(googlePlayApiClient.getSubscriptionPurchaseV2(eq("it.sailstudio.mygarage"), eq(token)))
                .thenReturn(googleResponse);

        mockMvc.perform(post("/api/v1/billing/google/verify")
                        .header("Authorization", "Bearer " + auth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GooglePurchaseVerificationRequest(token))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isPremium").value(false))
                .andExpect(jsonPath("$.tier").value("FREE"));
    }

    @Test
    @DisplayName("15. Precedenza PremiumGrant: un grant permanente prevale su un abbonamento Google")
    void premiumGrant_precedenceOverGoogleSubscription() throws Exception {
        AuthContext auth = registerUser("Grant Owner", "grant.override@example.com");
        User user = userRepository.findById(auth.userId()).orElseThrow();

        // Concessione Grant
        PremiumGrant grant = new PremiumGrant(user, GrantType.DEVELOPER, Instant.now(), "CTO", "Lifetime", null);
        premiumGrantRepository.saveAndFlush(grant);

        String token = "token_grant_override";
        String obfuscatedId = billingSecurityService.computeOwnerAccountHash(auth.userId());
        SubscriptionPurchaseV2 googleResponse = buildGooglePurchase(
                "SUBSCRIPTION_STATE_ACTIVE", "mygarage_premium_monthly", Instant.now().plus(30, ChronoUnit.DAYS),
                null, obfuscatedId, true
        );
        when(googlePlayApiClient.getSubscriptionPurchaseV2(eq("it.sailstudio.mygarage"), eq(token)))
                .thenReturn(googleResponse);

        mockMvc.perform(post("/api/v1/billing/google/verify")
                        .header("Authorization", "Bearer " + auth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GooglePurchaseVerificationRequest(token))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tier").value("PREMIUM"))
                .andExpect(jsonPath("$.origin").value("GRANT"))
                .andExpect(jsonPath("$.grantType").value("DEVELOPER"));
    }
}
