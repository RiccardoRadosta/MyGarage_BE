package com.ilmiogarage.dto.user;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Esito dell'eliminazione definitiva dell'account")
public record DeleteAccountResponse(
        @Schema(description = "Stato operazione", example = "ACCOUNT_DELETED")
        String status,

        @Schema(description = "Messaggio di conferma dell'eliminazione")
        String message,

        @Schema(description = "Indica se l'utente aveva un abbonamento Google Play con rinnovo automatico attivo")
        boolean hadActiveAutoRenewingSubscription
) {
    public static DeleteAccountResponse deleted(boolean hadActiveAutoRenewingSubscription) {
        String message = hadActiveAutoRenewingSubscription
                ? "Il tuo account MyGarage e tutti i dati associati sono stati eliminati definitivamente. "
                + "Ricorda che l'eventuale abbonamento Google Play attivo non viene annullato automaticamente: gestiscilo dal Google Play Store."
                : "Il tuo account MyGarage e tutti i dati associati sono stati eliminati definitivamente.";
        return new DeleteAccountResponse("ACCOUNT_DELETED", message, hadActiveAutoRenewingSubscription);
    }
}
