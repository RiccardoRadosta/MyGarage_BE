package com.ilmiogarage.dto.billing;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

@Schema(description = "Richiesta di verifica acquisto Google Play Billing")
public record GooglePurchaseVerificationRequest(
        @Schema(description = "Purchase token restituito da Google Play Billing", example = "inapp:it.sailstudio.mygarage:token_sample_12345", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "Il purchase token è obbligatorio.")
        String purchaseToken
) {
}
