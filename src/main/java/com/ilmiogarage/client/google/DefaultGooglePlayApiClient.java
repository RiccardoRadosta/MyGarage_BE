package com.ilmiogarage.client.google;

import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport;
import com.google.api.client.googleapis.json.GoogleJsonResponseException;
import com.google.api.client.http.HttpRequestInitializer;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.services.androidpublisher.AndroidPublisher;
import com.google.api.services.androidpublisher.AndroidPublisherScopes;
import com.google.api.services.androidpublisher.model.SubscriptionPurchaseV2;
import com.google.api.services.androidpublisher.model.SubscriptionPurchasesAcknowledgeRequest;
import com.google.auth.http.HttpCredentialsAdapter;
import com.google.auth.oauth2.GoogleCredentials;
import com.ilmiogarage.config.BillingProperties;
import com.ilmiogarage.exception.GooglePlayVerificationException;
import com.ilmiogarage.exception.InvalidPurchaseTokenException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Collections;

@Component
public class DefaultGooglePlayApiClient implements GooglePlayApiClient {

    private static final Logger log = LoggerFactory.getLogger(DefaultGooglePlayApiClient.class);

    private final BillingProperties billingProperties;
    private volatile AndroidPublisher cachedPublisher;

    public DefaultGooglePlayApiClient(BillingProperties billingProperties) {
        this.billingProperties = billingProperties;
    }

    private AndroidPublisher getPublisher() {
        if (cachedPublisher != null) {
            return cachedPublisher;
        }
        synchronized (this) {
            if (cachedPublisher != null) {
                return cachedPublisher;
            }
            String serviceAccountJson = billingProperties.getGoogle().getServiceAccountJson();
            if (serviceAccountJson == null || serviceAccountJson.isBlank()) {
                throw new GooglePlayVerificationException(
                        "Credenziali Google Play Service Account non configurate.",
                        HttpStatus.SERVICE_UNAVAILABLE
                );
            }
            try {
                ByteArrayInputStream credentialsStream = new ByteArrayInputStream(serviceAccountJson.getBytes(StandardCharsets.UTF_8));
                GoogleCredentials credentials = GoogleCredentials.fromStream(credentialsStream)
                        .createScoped(Collections.singleton(AndroidPublisherScopes.ANDROIDPUBLISHER));
                HttpRequestInitializer requestInitializer = new HttpCredentialsAdapter(credentials);

                cachedPublisher = new AndroidPublisher.Builder(
                        GoogleNetHttpTransport.newTrustedTransport(),
                        GsonFactory.getDefaultInstance(),
                        requestInitializer
                ).setApplicationName("MyGarageBackend").build();

                return cachedPublisher;
            } catch (IOException | GeneralSecurityException e) {
                log.error("Errore durante l'inizializzazione del client Android Publisher API: {}", e.getMessage());
                throw new GooglePlayVerificationException(
                        "Errore durante l'inizializzazione del client Google Play.",
                        HttpStatus.INTERNAL_SERVER_ERROR
                );
            }
        }
    }

    @Override
    public SubscriptionPurchaseV2 getSubscriptionPurchaseV2(String packageName, String purchaseToken) {
        try {
            AndroidPublisher publisher = getPublisher();
            return publisher.purchases()
                    .subscriptionsv2()
                    .get(packageName, purchaseToken)
                    .execute();
        } catch (GoogleJsonResponseException e) {
            log.warn("Google Play subscriptionsv2.get ha restituito codice HTTP {}", e.getStatusCode());
            if (e.getStatusCode() == 404) {
                throw new InvalidPurchaseTokenException("Purchase token non trovato o non valido su Google Play.");
            }
            throw new GooglePlayVerificationException("Errore durante la verifica con Google Play: HTTP " + e.getStatusCode());
        } catch (IOException e) {
            log.error("Errore di I/O durante la chiamata a Google Play subscriptionsv2.get: {}", e.getMessage());
            throw new GooglePlayVerificationException("Impossibile comunicare con i server di Google Play.");
        }
    }

    @Override
    public void acknowledgeSubscription(String packageName, String productId, String purchaseToken) {
        try {
            AndroidPublisher publisher = getPublisher();
            SubscriptionPurchasesAcknowledgeRequest requestBody = new SubscriptionPurchasesAcknowledgeRequest();
            publisher.purchases()
                    .subscriptions()
                    .acknowledge(packageName, productId, purchaseToken, requestBody)
                    .execute();
            log.info("Acknowledge Google Play completato per il package {} e prodotto {}", packageName, productId);
        } catch (GoogleJsonResponseException e) {
            log.warn("Google Play acknowledge ha restituito codice HTTP {}", e.getStatusCode());
            if (e.getStatusCode() == 404) {
                throw new InvalidPurchaseTokenException("Impossibile confermare l'acquisto: token non trovato su Google Play.");
            }
            throw new GooglePlayVerificationException("Errore durante l'acknowledge con Google Play: HTTP " + e.getStatusCode());
        } catch (IOException e) {
            log.error("Errore di I/O durante l'acknowledge con Google Play: {}", e.getMessage());
            throw new GooglePlayVerificationException("Impossibile comunicare con Google Play per confermare l'acquisto.");
        }
    }
}
