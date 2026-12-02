package com.ilmiogarage.dto.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

@Schema(description = "Richiesta di autenticazione o registrazione tramite Google Sign-In")
public record GoogleLoginRequest(
        @Schema(description = "ID Token Google (JWT) ottenuto dal flusso di autenticazione mobile", example = "eyJhbGciOiJSUzI1NiIs...", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "L'ID token Google è obbligatorio.")
        String idToken,

        @Schema(description = "Accettazione Termini di Servizio (obbligatoria solo per creazione nuovo account)")
        Boolean acceptedTerms,

        @Schema(description = "Presa visione Informativa Privacy (obbligatoria solo per creazione nuovo account)")
        Boolean acceptedPrivacy,

        @Schema(description = "Versione dei Termini di Servizio accettata (obbligatoria solo per nuovo account)")
        String termsVersion,

        @Schema(description = "Versione dell'Informativa Privacy presa in visione (obbligatoria solo per nuovo account)")
        String privacyVersion
) {
    public GoogleLoginRequest(String idToken) {
        this(idToken, null, null, null, null);
    }
}
