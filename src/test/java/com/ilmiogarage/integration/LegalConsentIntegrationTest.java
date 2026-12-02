package com.ilmiogarage.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ilmiogarage.dto.auth.GoogleLoginRequest;
import com.ilmiogarage.dto.auth.RegisterRequest;
import com.ilmiogarage.dto.user.DeleteAccountRequest;
import com.ilmiogarage.model.entity.User;
import com.ilmiogarage.model.entity.UserLegalAcceptance;
import com.ilmiogarage.model.enums.LegalDocumentType;
import com.ilmiogarage.model.enums.RegistrationFlowOrigin;
import com.ilmiogarage.repository.UserLegalAcceptanceRepository;
import com.ilmiogarage.repository.UserRepository;
import com.ilmiogarage.security.GoogleTokenVerifier;
import com.ilmiogarage.security.GoogleUserInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LegalConsentIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private UserLegalAcceptanceRepository acceptanceRepository;

    @MockBean
    private GoogleTokenVerifier googleTokenVerifier;

    @BeforeEach
    void setUp() {
        acceptanceRepository.deleteAll();
        userRepository.deleteAll();
    }

    @AfterEach
    void tearDown() {
        acceptanceRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    @DisplayName("1. Email: registrazione con consensi validi -> 201 e 2 record (TERMS e PRIVACY)")
    void emailRegister_validConsents_createsUserAndTwoRecords() throws Exception {
        RegisterRequest req = new RegisterRequest("Mario Rossi", "legal.ok@example.com", "Password123!", true, true, "1.0", "1.0");

        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.user.legalAcceptances").doesNotExist())
                .andReturn();

        UUID userId = UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString()).get("user").get("id").asText());
        List<UserLegalAcceptance> acceptances = acceptanceRepository.findAllByUserIdOrderByAcceptedAtDesc(userId);
        assertThat(acceptances).hasSize(2);
        assertThat(acceptances).extracting(UserLegalAcceptance::getDocumentType)
                .containsExactlyInAnyOrder(LegalDocumentType.TERMS, LegalDocumentType.PRIVACY);
        assertThat(acceptances).allSatisfy(a -> {
            assertThat(a.getDocumentVersion()).isEqualTo("1.0");
            assertThat(a.getFlowOrigin()).isEqualTo(RegistrationFlowOrigin.EMAIL);
            assertThat(a.getAcceptedAt()).isNotNull();
        });
    }

    @Test
    @DisplayName("2. Email: Termini non accettati -> 400 LEGAL_CONSENT_REQUIRED e nessun utente creato")
    void emailRegister_termsNotAccepted_failsAndCreatesNothing() throws Exception {
        RegisterRequest req = new RegisterRequest("Mario Rossi", "no.terms@example.com", "Password123!", false, true, "1.0", "1.0");

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("LEGAL_CONSENT_REQUIRED"));

        assertThat(userRepository.count()).isZero();
        assertThat(acceptanceRepository.count()).isZero();
    }

    @Test
    @DisplayName("3. Email: Privacy non presa in visione -> 400 LEGAL_CONSENT_REQUIRED e nessun utente creato")
    void emailRegister_privacyNotAccepted_failsAndCreatesNothing() throws Exception {
        RegisterRequest req = new RegisterRequest("Mario Rossi", "no.privacy@example.com", "Password123!", true, false, "1.0", "1.0");

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("LEGAL_CONSENT_REQUIRED"));

        assertThat(userRepository.count()).isZero();
        assertThat(acceptanceRepository.count()).isZero();
    }

    @Test
    @DisplayName("4. Email: versione Termini errata -> 400 LEGAL_CONSENT_REQUIRED e nessun utente creato")
    void emailRegister_wrongTermsVersion_failsAndCreatesNothing() throws Exception {
        RegisterRequest req = new RegisterRequest("Mario Rossi", "wrong.terms@example.com", "Password123!", true, true, "0.9", "1.0");

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("LEGAL_CONSENT_REQUIRED"));

        assertThat(userRepository.count()).isZero();
        assertThat(acceptanceRepository.count()).isZero();
    }

    @Test
    @DisplayName("5. Email: versione Privacy errata -> 400 LEGAL_CONSENT_REQUIRED e nessun utente creato")
    void emailRegister_wrongPrivacyVersion_failsAndCreatesNothing() throws Exception {
        RegisterRequest req = new RegisterRequest("Mario Rossi", "wrong.privacy@example.com", "Password123!", true, true, "1.0", "2.0");

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("LEGAL_CONSENT_REQUIRED"));

        assertThat(userRepository.count()).isZero();
        assertThat(acceptanceRepository.count()).isZero();
    }

    @Test
    @DisplayName("6. Google: nuovo account con consensi validi -> 200 e 2 record con origin GOOGLE")
    void googleRegister_validConsents_createsUserAndTwoRecords() throws Exception {
        String token = "google-new-valid";
        when(googleTokenVerifier.verify(token)).thenReturn(new GoogleUserInfo("sub-new-1", "google.ok@gmail.com", true, "Google Ok"));

        GoogleLoginRequest req = new GoogleLoginRequest(token, true, true, "1.0", "1.0");

        MvcResult result = mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andReturn();

        UUID userId = UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString()).get("user").get("id").asText());
        List<UserLegalAcceptance> acceptances = acceptanceRepository.findAllByUserIdOrderByAcceptedAtDesc(userId);
        assertThat(acceptances).hasSize(2);
        assertThat(acceptances).allSatisfy(a -> assertThat(a.getFlowOrigin()).isEqualTo(RegistrationFlowOrigin.GOOGLE));
    }

    @Test
    @DisplayName("7. Google: nuovo account senza consensi -> 400 LEGAL_CONSENT_REQUIRED e nessun utente creato")
    void googleRegister_missingConsents_failsAndCreatesNothing() throws Exception {
        String token = "google-new-no-consent";
        when(googleTokenVerifier.verify(token)).thenReturn(new GoogleUserInfo("sub-new-2", "google.noconsent@gmail.com", true, "No Consent"));

        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GoogleLoginRequest(token))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("LEGAL_CONSENT_REQUIRED"));

        assertThat(userRepository.count()).isZero();
        assertThat(acceptanceRepository.count()).isZero();
    }

    @Test
    @DisplayName("8. Google: nuovo account con versione errata -> 400 LEGAL_CONSENT_REQUIRED e nessun utente creato")
    void googleRegister_wrongVersion_failsAndCreatesNothing() throws Exception {
        String token = "google-new-wrong-ver";
        when(googleTokenVerifier.verify(token)).thenReturn(new GoogleUserInfo("sub-new-3", "google.wrongver@gmail.com", true, "Wrong Ver"));

        GoogleLoginRequest req = new GoogleLoginRequest(token, true, true, "0.5", "1.0");
        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("LEGAL_CONSENT_REQUIRED"));

        assertThat(userRepository.count()).isZero();
        assertThat(acceptanceRepository.count()).isZero();
    }

    @Test
    @DisplayName("9 & 10. Google: login utente esistente senza consensi -> 200 e nessun record duplicato")
    void googleLogin_existingUserWithoutConsents_succeedsWithoutDuplicates() throws Exception {
        User existing = userRepository.save(new User(UUID.randomUUID(), "Existing Google", "existing.g@gmail.com", null, "sub-existing-1"));
        String token = "google-existing-token";
        when(googleTokenVerifier.verify(token)).thenReturn(new GoogleUserInfo("sub-existing-1", "existing.g@gmail.com", true, "Existing Google"));

        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GoogleLoginRequest(token))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());

        assertThat(userRepository.count()).isEqualTo(1);
        assertThat(acceptanceRepository.findAllByUserIdOrderByAcceptedAtDesc(existing.getId())).isEmpty();
    }

    @Test
    @DisplayName("11. Google: email già esistente con password -> 409 EMAIL_ALREADY_EXISTS preservato")
    void googleLogin_existingEmailWithPassword_preserves409Conflict() throws Exception {
        RegisterRequest registerReq = new RegisterRequest("Local User", "hybrid.conflict@example.com", "Password123!", true, true, "1.0", "1.0");
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated());

        String token = "google-conflict-token";
        when(googleTokenVerifier.verify(token)).thenReturn(new GoogleUserInfo("sub-conflict", "hybrid.conflict@example.com", true, "Conflict"));

        mockMvc.perform(post("/api/v1/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GoogleLoginRequest(token, true, true, "1.0", "1.0"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_EXISTS"));

        assertThat(userRepository.count()).isEqualTo(1);
        assertThat(acceptanceRepository.count()).isEqualTo(2);
    }

    @Test
    @DisplayName("12. Delete Account elimina a cascata anche i record user_legal_acceptances")
    void deleteAccount_cascadesLegalAcceptances() throws Exception {
        RegisterRequest req = new RegisterRequest("Delete Legal", "delete.legal@example.com", "Password123!", true, true, "1.0", "1.0");
        MvcResult regResult = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode json = objectMapper.readTree(regResult.getResponse().getContentAsString());
        String accessToken = json.get("accessToken").asText();
        assertThat(acceptanceRepository.count()).isEqualTo(2);

        mockMvc.perform(post("/api/v1/users/me/delete")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DeleteAccountRequest("Password123!", null, false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCOUNT_DELETED"));

        assertThat(userRepository.count()).isZero();
        assertThat(acceptanceRepository.count()).isZero();
    }
}
