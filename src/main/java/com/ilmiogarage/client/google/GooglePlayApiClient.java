package com.ilmiogarage.client.google;

import com.google.api.services.androidpublisher.model.SubscriptionPurchaseV2;

public interface GooglePlayApiClient {

    /**
     * Recupera i dettagli di una sottoscrizione tramite la Google Play Developer API (Subscriptions v2).
     *
     * @param packageName   il package name dell'app (es. it.sailstudio.mygarage)
     * @param purchaseToken il purchase token ricevuto dal client
     * @return la risorsa SubscriptionPurchaseV2 restituita da Google
     */
    SubscriptionPurchaseV2 getSubscriptionPurchaseV2(String packageName, String purchaseToken);

    /**
     * Esegue l'acknowledge dell'abbonamento verso Google Play Developer API.
     *
     * @param packageName   il package name dell'app
     * @param productId     il product ID dell'abbonamento
     * @param purchaseToken il purchase token da confermare
     */
    void acknowledgeSubscription(String packageName, String productId, String purchaseToken);
}
