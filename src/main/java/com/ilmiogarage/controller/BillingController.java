package com.ilmiogarage.controller;

import com.ilmiogarage.dto.billing.GooglePurchaseVerificationRequest;
import com.ilmiogarage.dto.subscription.UserPlanInfo;
import com.ilmiogarage.security.SecurityUtils;
import com.ilmiogarage.service.GooglePlayBillingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/billing/google")
@Tag(name = "Billing", description = "Verifica acquisti e gestione abbonamenti Google Play")
@SecurityRequirement(name = "BearerAuth")
public class BillingController {

    private final GooglePlayBillingService googlePlayBillingService;

    public BillingController(GooglePlayBillingService googlePlayBillingService) {
        this.googlePlayBillingService = googlePlayBillingService;
    }

    @PostMapping("/verify")
    @Operation(summary = "Verifica acquisto Google Play Billing",
            description = "Verifica il purchase token con Google Play Developer API, associa in sicurezza l'ownership permanente, attiva il piano Premium ed esegue l'acknowledge.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Acquisto verificato e piano aggiornato con successo"),
            @ApiResponse(responseCode = "400", description = "Purchase token non valido, scaduto o prodotto non corrispondente"),
            @ApiResponse(responseCode = "401", description = "Non autenticato"),
            @ApiResponse(responseCode = "409", description = "Acquisto già associato o collegato a un altro account"),
            @ApiResponse(responseCode = "502", description = "Errore di comunicazione o verifica con Google Play")
    })
    public ResponseEntity<UserPlanInfo> verifyPurchase(@Valid @RequestBody GooglePurchaseVerificationRequest request) {
        UUID currentUserId = SecurityUtils.getCurrentUserId();
        UserPlanInfo updatedPlan = googlePlayBillingService.verifyPurchase(currentUserId, request.purchaseToken());
        return ResponseEntity.ok(updatedPlan);
    }
}
