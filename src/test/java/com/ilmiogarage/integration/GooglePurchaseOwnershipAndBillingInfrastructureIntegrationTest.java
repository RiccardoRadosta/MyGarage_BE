package com.ilmiogarage.integration;

import com.ilmiogarage.config.BillingProperties;
import com.ilmiogarage.model.entity.GooglePurchaseOwnership;
import com.ilmiogarage.model.entity.PremiumGrant;
import com.ilmiogarage.model.entity.User;
import com.ilmiogarage.model.entity.UserSubscription;
import com.ilmiogarage.model.enums.GooglePurchaseOwnershipStatus;
import com.ilmiogarage.model.enums.GrantType;
import com.ilmiogarage.model.enums.SubscriptionStatus;
import com.ilmiogarage.model.enums.SubscriptionTier;
import com.ilmiogarage.dto.subscription.UserPlanInfo;
import com.ilmiogarage.repository.GooglePurchaseOwnershipRepository;
import com.ilmiogarage.repository.PremiumGrantRepository;
import com.ilmiogarage.repository.UserRepository;
import com.ilmiogarage.repository.UserSubscriptionRepository;
import com.ilmiogarage.security.BillingSecurityService;
import com.ilmiogarage.service.SubscriptionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class GooglePurchaseOwnershipAndBillingInfrastructureIntegrationTest {

    @Autowired
    private GooglePurchaseOwnershipRepository googlePurchaseOwnershipRepository;

    @Autowired
    private UserSubscriptionRepository userSubscriptionRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PremiumGrantRepository premiumGrantRepository;

    @Autowired
    private SubscriptionService subscriptionService;

    @Autowired
    private BillingSecurityService billingSecurityService;

    @Autowired
    private BillingProperties billingProperties;

    @Test
    @DisplayName("1. Creazione e recupero di un record GooglePurchaseOwnership")
    void createAndFindGooglePurchaseOwnership() {
        String token = "test_purchase_token_alpha";
        String tokenHash = billingSecurityService.hashPurchaseToken(token);
        UUID userId = UUID.randomUUID();
        String ownerHash = billingSecurityService.computeOwnerAccountHash(userId);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);

        GooglePurchaseOwnership ownership = new GooglePurchaseOwnership(
                "GOOGLE_PLAY",
                tokenHash,
                ownerHash,
                null,
                GooglePurchaseOwnershipStatus.ACTIVE,
                now,
                now
        );

        GooglePurchaseOwnership saved = googlePurchaseOwnershipRepository.saveAndFlush(ownership);

        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getProvider()).isEqualTo("GOOGLE_PLAY");
        assertThat(saved.getPurchaseTokenHash()).isEqualTo(tokenHash);
        assertThat(saved.getOwnerAccountHash()).isEqualTo(ownerHash);
        assertThat(saved.getLinkedTokenHash()).isNull();
        assertThat(saved.getStatus()).isEqualTo(GooglePurchaseOwnershipStatus.ACTIVE);
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getUpdatedAt()).isNotNull();

        Optional<GooglePurchaseOwnership> found = googlePurchaseOwnershipRepository
                .findByProviderAndPurchaseTokenHash("GOOGLE_PLAY", tokenHash);
        assertThat(found).isPresent();
        assertThat(found.get().getOwnerAccountHash()).isEqualTo(ownerHash);
        assertThat(googlePurchaseOwnershipRepository.existsByProviderAndPurchaseTokenHash("GOOGLE_PLAY", tokenHash)).isTrue();
    }

    @Test
    @DisplayName("2. Unicità vincolo (provider, purchase_token_hash): inserimento duplicato genera DataIntegrityViolationException")
    void duplicateTokenHash_throwsDataIntegrityViolationException() {
        String tokenHash = billingSecurityService.hashPurchaseToken("duplicate_token_123");
        String ownerHash = billingSecurityService.computeOwnerAccountHash(UUID.randomUUID());

        GooglePurchaseOwnership first = new GooglePurchaseOwnership(
                "GOOGLE_PLAY", tokenHash, ownerHash, null,
                GooglePurchaseOwnershipStatus.ACTIVE, Instant.now(), Instant.now()
        );
        googlePurchaseOwnershipRepository.saveAndFlush(first);

        GooglePurchaseOwnership second = new GooglePurchaseOwnership(
                "GOOGLE_PLAY", tokenHash, ownerHash, null,
                GooglePurchaseOwnershipStatus.ACTIVE, Instant.now(), Instant.now()
        );

        assertThatThrownBy(() -> googlePurchaseOwnershipRepository.saveAndFlush(second))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("3. Impossibilità di associare lo stesso token a due proprietari diversi")
    void sameTokenDifferentOwners_rejectedByUniqueConstraint() {
        String tokenHash = billingSecurityService.hashPurchaseToken("shared_token_456");
        String ownerA = billingSecurityService.computeOwnerAccountHash(UUID.randomUUID());
        String ownerB = billingSecurityService.computeOwnerAccountHash(UUID.randomUUID());

        GooglePurchaseOwnership ownershipA = new GooglePurchaseOwnership(
                "GOOGLE_PLAY", tokenHash, ownerA, null,
                GooglePurchaseOwnershipStatus.ACTIVE, Instant.now(), Instant.now()
        );
        googlePurchaseOwnershipRepository.saveAndFlush(ownershipA);

        GooglePurchaseOwnership ownershipB = new GooglePurchaseOwnership(
                "GOOGLE_PLAY", tokenHash, ownerB, null,
                GooglePurchaseOwnershipStatus.ACTIVE, Instant.now(), Instant.now()
        );

        assertThatThrownBy(() -> googlePurchaseOwnershipRepository.saveAndFlush(ownershipB))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("4. Persistenza dell'ownership indipendente dalla tabella users: la cancellazione dell'utente non elimina l'ownership")
    void ownershipSurvivesUserDeletion() {
        User user = new User(UUID.randomUUID(), "Mario Rossi", "mario.rossi@example.com", "hash");
        user = userRepository.saveAndFlush(user);

        String token = "user_persisted_token_789";
        String tokenHash = billingSecurityService.hashPurchaseToken(token);
        String ownerHash = billingSecurityService.computeOwnerAccountHash(user.getId());

        GooglePurchaseOwnership ownership = new GooglePurchaseOwnership(
                "GOOGLE_PLAY", tokenHash, ownerHash, null,
                GooglePurchaseOwnershipStatus.ACTIVE, Instant.now(), Instant.now()
        );
        googlePurchaseOwnershipRepository.saveAndFlush(ownership);

        // Cancellazione fisica dell'utente
        userRepository.delete(user);
        userRepository.flush();

        // L'utente non esiste più
        assertThat(userRepository.findById(user.getId())).isEmpty();

        // L'ownership continua a esistere e il token rimane permanentemente registrato/bloccato
        Optional<GooglePurchaseOwnership> persistedOwnership = googlePurchaseOwnershipRepository
                .findByProviderAndPurchaseTokenHash("GOOGLE_PLAY", tokenHash);
        assertThat(persistedOwnership).isPresent();
        assertThat(persistedOwnership.get().getOwnerAccountHash()).isEqualTo(ownerHash);
    }

    @Test
    @DisplayName("5. Collegamento tra token nuovo e token precedente (linkedTokenHash)")
    void linkedTokenChain_searchByLinkedHash() {
        String oldToken = "old_token_base_plan";
        String oldTokenHash = billingSecurityService.hashPurchaseToken(oldToken);

        String newToken = "new_token_upgraded_plan";
        String newTokenHash = billingSecurityService.hashPurchaseToken(newToken);

        String ownerHash = billingSecurityService.computeOwnerAccountHash(UUID.randomUUID());

        // Token originale
        GooglePurchaseOwnership oldOwnership = new GooglePurchaseOwnership(
                "GOOGLE_PLAY", oldTokenHash, ownerHash, null,
                GooglePurchaseOwnershipStatus.SUPERSEDED, Instant.now().minus(30, ChronoUnit.DAYS), Instant.now()
        );
        googlePurchaseOwnershipRepository.saveAndFlush(oldOwnership);

        // Nuovo token derivato da quello precedente
        GooglePurchaseOwnership newOwnership = new GooglePurchaseOwnership(
                "GOOGLE_PLAY", newTokenHash, ownerHash, oldTokenHash,
                GooglePurchaseOwnershipStatus.ACTIVE, Instant.now(), Instant.now()
        );
        googlePurchaseOwnershipRepository.saveAndFlush(newOwnership);

        // Verifica ricerca per linkedTokenHash
        Optional<GooglePurchaseOwnership> childOwnership = googlePurchaseOwnershipRepository
                .findByProviderAndLinkedTokenHash("GOOGLE_PLAY", oldTokenHash);
        assertThat(childOwnership).isPresent();
        assertThat(childOwnership.get().getPurchaseTokenHash()).isEqualTo(newTokenHash);
        assertThat(childOwnership.get().getLinkedTokenHash()).isEqualTo(oldTokenHash);
    }

    @Test
    @DisplayName("6. Aggiornamento dello stato da ACTIVE a SUPERSEDED")
    void updateOwnershipStatus_activeToSuperseded() {
        String tokenHash = billingSecurityService.hashPurchaseToken("token_to_supersede");
        String ownerHash = billingSecurityService.computeOwnerAccountHash(UUID.randomUUID());

        GooglePurchaseOwnership ownership = new GooglePurchaseOwnership(
                "GOOGLE_PLAY", tokenHash, ownerHash, null,
                GooglePurchaseOwnershipStatus.ACTIVE, Instant.now(), Instant.now()
        );
        GooglePurchaseOwnership saved = googlePurchaseOwnershipRepository.saveAndFlush(ownership);
        assertThat(saved.getStatus()).isEqualTo(GooglePurchaseOwnershipStatus.ACTIVE);

        saved.setStatus(GooglePurchaseOwnershipStatus.SUPERSEDED);
        saved.setLastVerifiedAt(Instant.now());
        GooglePurchaseOwnership updated = googlePurchaseOwnershipRepository.saveAndFlush(saved);

        assertThat(updated.getStatus()).isEqualTo(GooglePurchaseOwnershipStatus.SUPERSEDED);
    }

    @Test
    @DisplayName("7. Compatibilità con UserSubscription: salvataggio con purchaseTokenHash, linkedTokenHash e acknowledged")
    void userSubscription_newFieldsCompatibility() {
        User user = new User(UUID.randomUUID(), "Sub User", "sub.user@example.com", "hash");
        user = userRepository.saveAndFlush(user);

        String purchaseToken = "google_subscription_token_xyz";
        String tokenHash = billingSecurityService.hashPurchaseToken(purchaseToken);
        String linkedHash = billingSecurityService.hashPurchaseToken("predecessor_token_abc");

        UserSubscription sub = new UserSubscription(
                user,
                "GOOGLE_PLAY",
                "mygarage_premium_monthly",
                purchaseToken,
                "GPA.1234-5678",
                SubscriptionStatus.ACTIVE,
                Instant.now().minus(5, ChronoUnit.DAYS),
                Instant.now().plus(25, ChronoUnit.DAYS),
                true
        );
        sub.setPurchaseTokenHash(tokenHash);
        sub.setLinkedTokenHash(linkedHash);
        sub.setAcknowledged(false);

        UserSubscription savedSub = userSubscriptionRepository.saveAndFlush(sub);

        assertThat(savedSub.getId()).isNotNull();
        assertThat(savedSub.getPurchaseToken()).isEqualTo(purchaseToken);
        assertThat(savedSub.getPurchaseTokenHash()).isEqualTo(tokenHash);
        assertThat(savedSub.getLinkedTokenHash()).isEqualTo(linkedHash);
        assertThat(savedSub.isAcknowledged()).isFalse();

        // Ricerca per hash del token
        Optional<UserSubscription> foundByHash = userSubscriptionRepository.findByPurchaseTokenHash(tokenHash);
        assertThat(foundByHash).isPresent();
        assertThat(foundByHash.get().getId()).isEqualTo(savedSub.getId());

        // Ricerca per linked token hash
        Optional<UserSubscription> foundByLinked = userSubscriptionRepository.findByLinkedTokenHash(linkedHash);
        assertThat(foundByLinked).isPresent();
        assertThat(foundByLinked.get().getId()).isEqualTo(savedSub.getId());
    }

    @Test
    @DisplayName("8. Persistenza del flag acknowledged: default false e aggiornamento a true")
    void userSubscription_acknowledgedLifecycle() {
        User user = new User(UUID.randomUUID(), "Ack User", "ack.user@example.com", "hash");
        user = userRepository.saveAndFlush(user);

        UserSubscription sub = new UserSubscription(
                user, "GOOGLE_PLAY", "mygarage_premium_monthly", "token_ack_test",
                "GPA.9999", SubscriptionStatus.ACTIVE, Instant.now(), Instant.now().plus(30, ChronoUnit.DAYS), true
        );
        UserSubscription saved = userSubscriptionRepository.saveAndFlush(sub);
        assertThat(saved.isAcknowledged()).isFalse();

        saved.setAcknowledged(true);
        UserSubscription updated = userSubscriptionRepository.saveAndFlush(saved);
        assertThat(updated.isAcknowledged()).isTrue();
    }

    @Test
    @DisplayName("9. Compatibilità con PremiumGrant: i grant continuano ad avere precedenza assoluta")
    void premiumGrant_precedencePreservedWithNewSubscriptionModel() {
        User user = new User(UUID.randomUUID(), "Grant Priority User", "grant.prio@example.com", "hash");
        user = userRepository.saveAndFlush(user);

        // Abbonamento Google valido
        UserSubscription sub = new UserSubscription(
                user, "GOOGLE_PLAY", "mygarage_premium_monthly", "token_prio",
                "GPA.1111", SubscriptionStatus.ACTIVE, Instant.now().minus(1, ChronoUnit.DAYS),
                Instant.now().plus(30, ChronoUnit.DAYS), true
        );
        sub.setPurchaseTokenHash(billingSecurityService.hashPurchaseToken("token_prio"));
        sub.setAcknowledged(true);
        userSubscriptionRepository.saveAndFlush(sub);

        // Grant permanente
        PremiumGrant grant = new PremiumGrant(user, GrantType.DEVELOPER, Instant.now(), "Lead Dev", "Full access", null);
        premiumGrantRepository.saveAndFlush(grant);

        UserPlanInfo planInfo = subscriptionService.getUserPlanInfo(user.getId());
        assertThat(planInfo.tier()).isEqualTo(SubscriptionTier.PREMIUM);
        assertThat(planInfo.isPremium()).isTrue();
        assertThat(planInfo.origin()).isEqualTo(UserPlanInfo.PlanOrigin.GRANT);
        // Il grant ha precedenza e valorizza il tipo grant
        assertThat(planInfo.grantType()).isEqualTo(GrantType.DEVELOPER);
    }

    @Test
    @DisplayName("10. Regressione SubscriptionService: isPremium() e getUserPlanInfo() funzionano regolarmente")
    void subscriptionService_regressionCheck() {
        User user = new User(UUID.randomUUID(), "Regress User", "regress@example.com", "hash");
        user = userRepository.saveAndFlush(user);

        // Inizialmente utente Free
        assertThat(subscriptionService.isPremium(user.getId())).isFalse();
        UserPlanInfo freePlan = subscriptionService.getUserPlanInfo(user.getId());
        assertThat(freePlan.tier()).isEqualTo(SubscriptionTier.FREE);
        assertThat(freePlan.isPremium()).isFalse();

        // Aggiunta subscription con i nuovi campi
        UserSubscription sub = new UserSubscription(
                user, "GOOGLE_PLAY", "mygarage_premium_monthly", "token_regress",
                "GPA.2222", SubscriptionStatus.ACTIVE, Instant.now().minus(2, ChronoUnit.DAYS),
                Instant.now().plus(28, ChronoUnit.DAYS), true
        );
        sub.setPurchaseTokenHash(billingSecurityService.hashPurchaseToken("token_regress"));
        sub.setAcknowledged(true);
        userSubscriptionRepository.saveAndFlush(sub);

        // Ora utente Premium
        assertThat(subscriptionService.isPremium(user.getId())).isTrue();
        UserPlanInfo premiumPlan = subscriptionService.getUserPlanInfo(user.getId());
        assertThat(premiumPlan.tier()).isEqualTo(SubscriptionTier.PREMIUM);
        assertThat(premiumPlan.isPremium()).isTrue();
        assertThat(premiumPlan.origin()).isEqualTo(UserPlanInfo.PlanOrigin.GOOGLE_PLAY);
        assertThat(premiumPlan.subscriptionStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    }

    @Test
    @DisplayName("11. BillingSecurityService: calcolo corretto di SHA-256 e HMAC-SHA256, determinismo e validazione")
    void billingSecurityService_hashingAndValidation() {
        String token = "  sample_raw_token_xyz  ";
        String hash1 = billingSecurityService.hashPurchaseToken(token);
        String hash2 = billingSecurityService.hashPurchaseToken("sample_raw_token_xyz");

        // SHA-256 produce 64 caratteri esadecimali
        assertThat(hash1).hasSize(64);
        // Trimming automatico produce hash deterministico identico
        assertThat(hash1).isEqualTo(hash2);

        UUID userId = UUID.fromString("11111111-2222-3333-4444-555555555555");
        String ownerHash1 = billingSecurityService.computeOwnerAccountHash(userId);
        String ownerHash2 = billingSecurityService.computeOwnerAccountHash(userId);

        // HMAC-SHA256 produce 64 caratteri esadecimali
        assertThat(ownerHash1).hasSize(64);
        assertThat(ownerHash1).isEqualTo(ownerHash2);

        // Utenti diversi producono hash diversi
        String ownerHashOther = billingSecurityService.computeOwnerAccountHash(UUID.randomUUID());
        assertThat(ownerHash1).isNotEqualTo(ownerHashOther);

        // Validazione input invalidi
        assertThatThrownBy(() -> billingSecurityService.hashPurchaseToken(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> billingSecurityService.hashPurchaseToken("   "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> billingSecurityService.computeOwnerAccountHash(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("12. BillingProperties: configurazione package name, product id e hmac secret")
    void billingProperties_correctlyLoaded() {
        assertThat(billingProperties.getGoogle().getPackageName()).isEqualTo("it.sailstudio.mygarage");
        assertThat(billingProperties.getGoogle().getProductId()).isEqualTo("mygarage_premium_monthly");
        assertThat(billingProperties.getAccountHmacSecret()).isNotBlank();
    }

    @Test
    @DisplayName("13. application.yml: verifica del placeholder ${GOOGLE_PLAY_PACKAGE_NAME:it.sailstudio.mygarage}")
    void applicationYml_googlePlayPackageNamePlaceholderResolution() throws IOException {
        // Carica direttamente il file application.yml dal classpath
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        List<PropertySource<?>> sources = loader.load("application.yml", new ClassPathResource("application.yml"));
        assertThat(sources).isNotEmpty();
        PropertySource<?> ymlPropertySource = sources.get(0);

        // Caso A: Assenza della variabile GOOGLE_PLAY_PACKAGE_NAME -> risoluzione sul fallback di default it.sailstudio.mygarage
        MockEnvironment envWithoutVar = new MockEnvironment();
        envWithoutVar.getPropertySources().addLast(ymlPropertySource);
        ConfigurationPropertySources.attach(envWithoutVar);

        assertThat(envWithoutVar.getProperty("app.billing.google.package-name"))
                .isEqualTo("it.sailstudio.mygarage");

        BillingProperties propsWithoutVar = new BillingProperties();
        Binder.get(envWithoutVar).bind("app.billing", Bindable.ofInstance(propsWithoutVar));
        assertThat(propsWithoutVar.getGoogle().getPackageName())
                .isEqualTo("it.sailstudio.mygarage");

        // Caso B: Presenza della variabile d'ambiente GOOGLE_PLAY_PACKAGE_NAME -> sovrascrittura del default
        MockEnvironment envWithVar = new MockEnvironment();
        envWithVar.setProperty("GOOGLE_PLAY_PACKAGE_NAME", "custom.override.package");
        envWithVar.getPropertySources().addLast(ymlPropertySource);
        ConfigurationPropertySources.attach(envWithVar);

        assertThat(envWithVar.getProperty("app.billing.google.package-name"))
                .isEqualTo("custom.override.package");

        BillingProperties propsWithVar = new BillingProperties();
        Binder.get(envWithVar).bind("app.billing", Bindable.ofInstance(propsWithVar));
        assertThat(propsWithVar.getGoogle().getPackageName())
                .isEqualTo("custom.override.package");
    }
}
