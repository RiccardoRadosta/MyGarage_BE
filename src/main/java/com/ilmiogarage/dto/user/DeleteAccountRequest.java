package com.ilmiogarage.dto.user;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Richiesta di eliminazione definitiva dell'account autenticato")
public record DeleteAccountRequest(
        @Schema(description = "Password corrente (obbligatoria per account registrati con email/password)")
        String password,

        @Schema(description = "Google ID Token recente (obbligatorio per account solo Google)")
        String googleIdToken,

        @Schema(description = "Conferma esplicita della presa visione che l'eliminazione dell'account non annulla eventuali abbonamenti Google Play attivi")
        boolean confirmActiveSubscriptionCancellationWarning
) {
}
