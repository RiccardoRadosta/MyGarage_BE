package com.ilmiogarage.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.billing")
public class BillingProperties {

    private Google google = new Google();
    private String accountHmacSecret;
    private String accountHmacPreviousSecrets;

    public Google getGoogle() {
        return google;
    }

    public void setGoogle(Google google) {
        this.google = google;
    }

    public String getAccountHmacSecret() {
        return accountHmacSecret;
    }

    public void setAccountHmacSecret(String accountHmacSecret) {
        this.accountHmacSecret = accountHmacSecret;
    }

    public String getAccountHmacPreviousSecrets() {
        return accountHmacPreviousSecrets;
    }

    public void setAccountHmacPreviousSecrets(String accountHmacPreviousSecrets) {
        this.accountHmacPreviousSecrets = accountHmacPreviousSecrets;
    }

    public static class Google {
        private String packageName = "it.sailstudio.mygarage";
        private String productId = "mygarage_premium_monthly";
        private String serviceAccountJson;

        public String getPackageName() {
            return packageName;
        }

        public void setPackageName(String packageName) {
            this.packageName = packageName;
        }

        public String getProductId() {
            return productId;
        }

        public void setProductId(String productId) {
            this.productId = productId;
        }

        public String getServiceAccountJson() {
            return serviceAccountJson;
        }

        public void setServiceAccountJson(String serviceAccountJson) {
            this.serviceAccountJson = serviceAccountJson;
        }
    }
}
