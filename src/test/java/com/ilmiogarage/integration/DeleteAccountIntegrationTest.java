package com.ilmiogarage.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ilmiogarage.dto.auth.GoogleLoginRequest;
import com.ilmiogarage.dto.auth.RegisterRequest;
import com.ilmiogarage.dto.user.DeleteAccountRequest;
import com.ilmiogarage.exception.UnauthorizedException;
import com.ilmiogarage.model.entity.GooglePurchaseOwnership;
import com.ilmiogarage.model.entity.MaintenanceAttachment;
import com.ilmiogarage.model.entity.MaintenanceRecord;
import com.ilmiogarage.model.entity.PasswordResetToken;
import com.ilmiogarage.model.entity.PremiumGrant;
import com.ilmiogarage.model.entity.User;
import com.ilmiogarage.model.entity.UserSubscription;
import com.ilmiogarage.model.entity.Vehicle;
import com.ilmiogarage.model.enums.GooglePurchaseOwnershipStatus;
import com.ilmiogarage.model.enums.GrantType;
import com.ilmiogarage.model.enums.MaintenanceType;
import com.ilmiogarage.model.enums.SubscriptionStatus;
import com.ilmiogarage.model.enums.VehicleIcon;
import com.ilmiogarage.repository.GooglePurchaseOwnershipRepository;
import com.ilmiogarage.repository.MaintenanceAttachmentRepository;
import com.ilmiogarage.repository.MaintenanceRecordRepository;
import com.ilmiogarage.repository.PasswordResetTokenRepository;
import com.ilmiogarage.repository.PremiumGrantRepository;
import com.ilmiogarage.repository.RefreshTokenRepository;
import com.ilmiogarage.repository.UserRepository;
import com.ilmiogarage.repository.UserSubscriptionRepository;
import com.ilmiogarage.repository.VehicleRepository;
import com.ilmiogarage.security.BillingSecurityService;
import com.ilmiogarage.security.GoogleTokenVerifier;
import com.ilmiogarage.security.GoogleUserInfo;
import com.ilmiogarage.service.EmailService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DeleteAccountIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @SpyBean
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private PasswordResetTokenRepository passwordResetTokenRepository;

    @Autowired
    private VehicleRepository vehicleRepository;

    @Autowired
    private MaintenanceRecordRepository maintenanceRecordRepository;

    @Autowired
    private MaintenanceAttachmentRepository attachmentRepository;

    @Autowired
    private UserSubscriptionRepository subscriptionRepository;

    @Autowired
    private PremiumGrantRepository premiumGrantRepository;

    @Autowired
    private GooglePurchaseOwnershipRepository ownershipRepository;

    @Autowired
    private BillingSecurityService billingSecurityService;

    @MockBean
    private GoogleTokenVerifier googleTokenVerifier;

    @MockBean
    private EmailService emailService;

    @AfterEach
    void tearDown() {
        reset(userRepository);
        ownershipRepository.deleteAll();
        userRepository.deleteAll();
    }

    private AuthSession registerLocalUser(String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterRequest("Test User", email, password, true, true, "1.0", "1.0"))))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return new AuthSession(
                UUID.fromString(json.get("user").get("id").asText()),
                json.get("accessToken").asText(),
                json.get("refreshToken").asText()
        );
    }

    private AuthSession loginGoogleUser(String sub, String email, String idToken) throws Exception {
        when(googleTokenVerifier.verify(idToken)).thenReturn(new GoogleUserInfo(sub, email, true, "Google User"));
        MvcResult result = mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GoogleLoginRequest(idToken, true, true, "1.0", "1.0"))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return new AuthSession(
                UUID.fromString(json.get("user").get("id").asText()),
                json.get("accessToken").asText(),
                json.get("refreshToken").asText()
        );
    }

    @Test
    @DisplayName("1. Account email/password con password corretta: eliminazione completata")
    void deleteLocalAccount_validPassword_succeeds() throws Exception {
        AuthSession session = registerLocalUser("delete.local@example.com", "Password123!");

        mockMvc.perform(post("/api/v1/users/me/delete")
                        .header("Authorization", "Bearer " + session.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DeleteAccountRequest("Password123!", null, false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCOUNT_DELETED"))
                .andExpect(jsonPath("$.hadActiveAutoRenewingSubscription").value(false))
                .andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.userId").doesNotExist());

        assertThat(userRepository.findById(session.userId())).isEmpty();
        verify(emailService).sendAccountDeletionConfirmationEmail("delete.local@example.com", "Test User");
    }

    @Test
    @DisplayName("2. Account email/password con password errata: 401 e nessun dato eliminato")
    void deleteLocalAccount_wrongPassword_returns401AndKeepsData() throws Exception {
        AuthSession session = registerLocalUser("wrong.pass@example.com", "Password123!");

        mockMvc.perform(post("/api/v1/users/me/delete")
                        .header("Authorization", "Bearer " + session.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DeleteAccountRequest("WrongPassword!", null, false))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        assertThat(userRepository.findById(session.userId())).isPresent();
    }

    @Test
    @DisplayName("3. Account Google con token valido: eliminazione completata")
    void deleteGoogleAccount_validToken_succeeds() throws Exception {
        String sub = "google-sub-delete-ok";
        String email = "google.delete@gmail.com";
        String loginToken = "google-token-login";
        AuthSession session = loginGoogleUser(sub, email, loginToken);

        String freshToken = "google-token-fresh";
        when(googleTokenVerifier.verify(freshToken)).thenReturn(new GoogleUserInfo(sub, email, true, "Google User"));

        mockMvc.perform(post("/api/v1/users/me/delete")
                        .header("Authorization", "Bearer " + session.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DeleteAccountRequest(null, freshToken, false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCOUNT_DELETED"));

        assertThat(userRepository.findById(session.userId())).isEmpty();
    }

    @Test
    @DisplayName("4. Account Google con token non valido o subject diverso: 401 e nessun dato eliminato")
    void deleteGoogleAccount_invalidOrMismatchedSubject_returns401() throws Exception {
        String sub = "google-sub-owner";
        AuthSession session = loginGoogleUser(sub, "owner@gmail.com", "token-login");

        when(googleTokenVerifier.verify("other-user-token"))
                .thenReturn(new GoogleUserInfo("google-sub-attacker", "attacker@gmail.com", true, "Attacker"));

        mockMvc.perform(post("/api/v1/users/me/delete")
                        .header("Authorization", "Bearer " + session.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DeleteAccountRequest(null, "other-user-token", false))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        when(googleTokenVerifier.verify("bad-token"))
                .thenThrow(new UnauthorizedException("Token Google non valido."));

        mockMvc.perform(post("/api/v1/users/me/delete")
                        .header("Authorization", "Bearer " + session.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DeleteAccountRequest(null, "bad-token", false))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        assertThat(userRepository.findById(session.userId())).isPresent();
    }

    @Test
    @DisplayName("5. Utente con veicoli, manutenzioni, costi, allegati e token: cancellazione completa a cascata")
    void deleteUserWithVehiclesMaintenancesAttachmentsAndTokens_cascadesAll() throws Exception {
        AuthSession session = registerLocalUser("full.data@example.com", "Password123!");
        User user = userRepository.findById(session.userId()).orElseThrow();

        passwordResetTokenRepository.save(new PasswordResetToken(user, "reset-hash-" + UUID.randomUUID(), Instant.now().plus(15, ChronoUnit.MINUTES)));

        Vehicle vehicle = vehicleRepository.save(new Vehicle(user, VehicleIcon.car, "Fiat", "Panda", 2021, "AB123CD", 35000, true));
        MaintenanceRecord maintenance = maintenanceRecordRepository.save(new MaintenanceRecord(
                user, vehicle, MaintenanceType.OIL_CHANGE, null, LocalDate.now(), 35000, new BigDecimal("149.90"), "Tagliando"
        ));

        MaintenanceAttachment attachment = new MaintenanceAttachment();
        attachment.setMaintenance(maintenance);
        attachment.setFileName("ricevuta.pdf");
        attachment.setContentType("application/pdf");
        attachment.setFileSize(12);
        attachment.setData("%PDF-1.4test".getBytes());
        attachmentRepository.save(attachment);

        assertThat(vehicleRepository.count()).isEqualTo(1);
        assertThat(maintenanceRecordRepository.count()).isEqualTo(1);
        assertThat(attachmentRepository.count()).isEqualTo(1);
        assertThat(refreshTokenRepository.findByToken(session.refreshToken())).isPresent();

        mockMvc.perform(post("/api/v1/users/me/delete")
                        .header("Authorization", "Bearer " + session.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DeleteAccountRequest("Password123!", null, false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCOUNT_DELETED"));

        assertThat(userRepository.findById(session.userId())).isEmpty();
        assertThat(vehicleRepository.count()).isZero();
        assertThat(maintenanceRecordRepository.count()).isZero();
        assertThat(attachmentRepository.count()).isZero();
        assertThat(refreshTokenRepository.count()).isZero();
        assertThat(passwordResetTokenRepository.count()).isZero();
    }

    @Test
    @DisplayName("6 & 9. Utente con abbonamento Google Play attivo in auto-rinnovo: richiede conferma e preserva google_purchase_ownerships")
    void deleteUserWithActiveAutoRenewingSubscription_requiresConfirmationAndPreservesOwnership() throws Exception {
        AuthSession session = registerLocalUser("sub.active@example.com", "Password123!");
        User user = userRepository.findById(session.userId()).orElseThrow();

        String purchaseToken = "gp-token-active-123";
        String tokenHash = billingSecurityService.hashPurchaseToken(purchaseToken);
        String ownerHash = billingSecurityService.computeOwnerAccountHash(user.getId());

        subscriptionRepository.save(new UserSubscription(
                user, "GOOGLE_PLAY", "mygarage_premium_monthly", purchaseToken, "GPA.1234",
                SubscriptionStatus.ACTIVE, Instant.now().minus(5, ChronoUnit.DAYS),
                Instant.now().plus(25, ChronoUnit.DAYS), true
        ));
        ownershipRepository.save(new GooglePurchaseOwnership(
                "GOOGLE_PLAY", tokenHash, ownerHash, null,
                GooglePurchaseOwnershipStatus.ACTIVE, Instant.now().minus(5, ChronoUnit.DAYS), Instant.now()
        ));

        // 1. Senza conferma esplicita -> 409 SUBSCRIPTION_CONFIRMATION_REQUIRED
        mockMvc.perform(post("/api/v1/users/me/delete")
                        .header("Authorization", "Bearer " + session.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DeleteAccountRequest("Password123!", null, false))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUBSCRIPTION_CONFIRMATION_REQUIRED"));

        assertThat(userRepository.findById(session.userId())).isPresent();
        assertThat(subscriptionRepository.count()).isEqualTo(1);

        // 2. Con conferma esplicita -> 200 ACCOUNT_DELETED, subscription eliminata, ownership preservata
        mockMvc.perform(post("/api/v1/users/me/delete")
                        .header("Authorization", "Bearer " + session.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DeleteAccountRequest("Password123!", null, true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCOUNT_DELETED"))
                .andExpect(jsonPath("$.hadActiveAutoRenewingSubscription").value(true));

        assertThat(userRepository.findById(session.userId())).isEmpty();
        assertThat(subscriptionRepository.count()).isZero();
        assertThat(ownershipRepository.findByProviderAndPurchaseTokenHash("GOOGLE_PLAY", tokenHash)).isPresent();
    }

    @Test
    @DisplayName("7. Utente con abbonamento Google Play attivo ma non in rinnovo: eliminazione diretta senza 409")
    void deleteUserWithNonRenewingSubscription_succeedsWithoutExtraConfirmation() throws Exception {
        AuthSession session = registerLocalUser("sub.nonrenew@example.com", "Password123!");
        User user = userRepository.findById(session.userId()).orElseThrow();

        subscriptionRepository.save(new UserSubscription(
                user, "GOOGLE_PLAY", "mygarage_premium_monthly", "gp-token-canceled-456", "GPA.5678",
                SubscriptionStatus.CANCELED, Instant.now().minus(10, ChronoUnit.DAYS),
                Instant.now().plus(20, ChronoUnit.DAYS), false
        ));

        mockMvc.perform(post("/api/v1/users/me/delete")
                        .header("Authorization", "Bearer " + session.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DeleteAccountRequest("Password123!", null, false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCOUNT_DELETED"))
                .andExpect(jsonPath("$.hadActiveAutoRenewingSubscription").value(false));

        assertThat(userRepository.findById(session.userId())).isEmpty();
        assertThat(subscriptionRepository.count()).isZero();
    }

    @Test
    @DisplayName("8. Utente con grant permanente (DEVELOPER/TESTER/COLLABORATOR): eliminato con l'account")
    void deleteUserWithPermanentGrant_deletesGrantToo() throws Exception {
        AuthSession session = registerLocalUser("grant.dev@example.com", "Password123!");
        User user = userRepository.findById(session.userId()).orElseThrow();

        premiumGrantRepository.save(new PremiumGrant(
                user, GrantType.DEVELOPER, Instant.now(), "admin", "Permanent dev access", null
        ));
        assertThat(premiumGrantRepository.count()).isEqualTo(1);

        mockMvc.perform(post("/api/v1/users/me/delete")
                        .header("Authorization", "Bearer " + session.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DeleteAccountRequest("Password123!", null, false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCOUNT_DELETED"));

        assertThat(userRepository.findById(session.userId())).isEmpty();
        assertThat(premiumGrantRepository.count()).isZero();
    }

    @Test
    @DisplayName("10 & 11. Invalidazione immediata vecchio JWT e doppia richiesta di cancellazione -> 401")
    void deletedUserJwt_rejectedImmediatelyAndDoubleDeleteFailsWith401() throws Exception {
        AuthSession session = registerLocalUser("jwt.invalidate@example.com", "Password123!");

        mockMvc.perform(post("/api/v1/users/me/delete")
                        .header("Authorization", "Bearer " + session.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DeleteAccountRequest("Password123!", null, false))))
                .andExpect(status().isOk());

        // Chiamata successiva con il vecchio access token -> 401 Unauthorized
        mockMvc.perform(get("/api/v1/users/me")
                        .header("Authorization", "Bearer " + session.accessToken()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        // Seconda richiesta di eliminazione con il vecchio JWT -> 401 Unauthorized
        mockMvc.perform(post("/api/v1/users/me/delete")
                        .header("Authorization", "Bearer " + session.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DeleteAccountRequest("Password123!", null, false))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("12a. Errore durante la transazione DB: rollback completo senza cancellazioni parziali")
    void databaseErrorDuringDeletion_rollsBackCompletely() throws Exception {
        AuthSession session = registerLocalUser("rollback.test@example.com", "Password123!");
        User user = userRepository.findById(session.userId()).orElseThrow();
        vehicleRepository.save(new Vehicle(user, VehicleIcon.motorbike, "Ducati", "Monster", 2022, "ZZ999ZZ", 5000, true));

        doThrow(new RuntimeException("Simulated DB failure")).when(userRepository).delete(any(User.class));

        mockMvc.perform(post("/api/v1/users/me/delete")
                        .header("Authorization", "Bearer " + session.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DeleteAccountRequest("Password123!", null, false))))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));

        reset(userRepository);
        assertThat(userRepository.findById(session.userId())).isPresent();
        assertThat(vehicleRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("12b. Errore invio email post-transazione: cancellazione comunque completata")
    void emailFailureAfterDeletion_doesNotRollbackDeletion() throws Exception {
        AuthSession session = registerLocalUser("email.fail@example.com", "Password123!");
        doThrow(new RuntimeException("Brevo unavailable"))
                .when(emailService).sendAccountDeletionConfirmationEmail(anyString(), anyString());

        mockMvc.perform(post("/api/v1/users/me/delete")
                        .header("Authorization", "Bearer " + session.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DeleteAccountRequest("Password123!", null, false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCOUNT_DELETED"));

        assertThat(userRepository.findById(session.userId())).isEmpty();
    }

    private record AuthSession(UUID userId, String accessToken, String refreshToken) {
    }
}
