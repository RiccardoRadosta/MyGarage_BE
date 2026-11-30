package com.ilmiogarage.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

@Service
public class BillingSecurityService {

    public record HmacVerificationResult(boolean matched, boolean requiresReKeying) {
        public static HmacVerificationResult noMatch() {
            return new HmacVerificationResult(false, false);
        }

        public static HmacVerificationResult matchCurrent() {
            return new HmacVerificationResult(true, false);
        }

        public static HmacVerificationResult matchPrevious() {
            return new HmacVerificationResult(true, true);
        }
    }

    private final String hmacSecret;
    private final List<String> previousHmacSecrets;

    public BillingSecurityService(
            @Value("${app.billing.account-hmac-secret:}") String hmacSecret,
            @Value("${app.billing.account-hmac-previous-secrets:}") String previousSecretsConfig) {
        this.hmacSecret = hmacSecret != null ? hmacSecret.trim() : "";
        this.previousHmacSecrets = parsePreviousSecrets(previousSecretsConfig);
    }

    private List<String> parsePreviousSecrets(String config) {
        if (config == null || config.isBlank()) {
            return Collections.emptyList();
        }
        return Arrays.stream(config.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    /**
     * Calcola l'hash crittografico SHA-256 del purchase token fornito da Google Play.
     * Restituisce una stringa esadecimale di 64 caratteri.
     */
    public String hashPurchaseToken(String purchaseToken) {
        if (purchaseToken == null || purchaseToken.isBlank()) {
            throw new IllegalArgumentException("Il purchase token non può essere nullo o vuoto.");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(purchaseToken.trim().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Algoritmo SHA-256 non disponibile nel runtime JVM", e);
        }
    }

    /**
     * Calcola l'identificativo pseudonimizzato permanente del proprietario dell'acquisto
     * tramite HMAC-SHA256 dell'identificativo utente (UUID) utilizzando la chiave corrente.
     * Restituisce una stringa esadecimale di 64 caratteri.
     */
    public String computeOwnerAccountHash(UUID userId) {
        if (userId == null) {
            throw new IllegalArgumentException("L'identificativo utente non può essere nullo.");
        }
        if (hmacSecret.isEmpty()) {
            throw new IllegalStateException("Chiave HMAC non configurata per la fatturazione (app.billing.account-hmac-secret).");
        }
        return computeHmacWithSecret(hmacSecret, userId);
    }

    /**
     * Calcola la lista degli HMAC candidati per l'utente, partendo da quello con la chiave corrente
     * e proseguendo con tutte le chiavi storiche configurate.
     */
    public List<String> computeCandidateOwnerAccountHashes(UUID userId) {
        if (userId == null) {
            throw new IllegalArgumentException("L'identificativo utente non può essere nullo.");
        }
        List<String> candidates = new ArrayList<>();
        if (!hmacSecret.isEmpty()) {
            candidates.add(computeHmacWithSecret(hmacSecret, userId));
        }
        for (String prevSecret : previousHmacSecrets) {
            candidates.add(computeHmacWithSecret(prevSecret, userId));
        }
        return candidates;
    }

    /**
     * Verifica in modo costante (resistente a timing attack) se lo storedOwnerHash corrisponde
     * all'utente, verificando prima la chiave corrente e poi le chiavi precedenti.
     */
    public HmacVerificationResult verifyOwner(UUID userId, String storedOwnerHash) {
        if (userId == null || storedOwnerHash == null || storedOwnerHash.isBlank()) {
            return HmacVerificationResult.noMatch();
        }

        byte[] storedBytes = storedOwnerHash.trim().getBytes(StandardCharsets.UTF_8);

        // 1. Verifica con chiave corrente
        if (!hmacSecret.isEmpty()) {
            String currentHash = computeHmacWithSecret(hmacSecret, userId);
            byte[] currentBytes = currentHash.getBytes(StandardCharsets.UTF_8);
            if (MessageDigest.isEqual(currentBytes, storedBytes)) {
                return HmacVerificationResult.matchCurrent();
            }
        }

        // 2. Verifica con chiavi storiche
        for (String prevSecret : previousHmacSecrets) {
            String candidateHash = computeHmacWithSecret(prevSecret, userId);
            byte[] candidateBytes = candidateHash.getBytes(StandardCharsets.UTF_8);
            if (MessageDigest.isEqual(candidateBytes, storedBytes)) {
                return HmacVerificationResult.matchPrevious();
            }
        }

        return HmacVerificationResult.noMatch();
    }

    public boolean matchesOwner(UUID userId, String storedOwnerHash) {
        return verifyOwner(userId, storedOwnerHash).matched();
    }

    public boolean requiresReKeying(UUID userId, String storedOwnerHash) {
        return verifyOwner(userId, storedOwnerHash).requiresReKeying();
    }

    private String computeHmacWithSecret(String secret, UUID userId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            SecretKeySpec secretKey = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            mac.init(secretKey);
            byte[] hmacBytes = mac.doFinal(userId.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hmacBytes);
        } catch (Exception e) {
            throw new IllegalStateException("Errore durante il calcolo dell'HMAC-SHA256 per l'utente", e);
        }
    }

    public boolean isHmacConfigured() {
        return !hmacSecret.isEmpty();
    }
}
