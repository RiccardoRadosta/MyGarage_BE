package com.ilmiogarage.service;

import com.ilmiogarage.dto.user.DeleteAccountRequest;
import com.ilmiogarage.dto.user.DeleteAccountResponse;
import com.ilmiogarage.dto.user.UpdateUserRequest;
import com.ilmiogarage.dto.user.UserResponse;
import com.ilmiogarage.exception.EmailAlreadyExistsException;
import com.ilmiogarage.exception.ResourceNotFoundException;
import com.ilmiogarage.exception.SubscriptionConfirmationRequiredException;
import com.ilmiogarage.exception.UnauthorizedException;
import com.ilmiogarage.mapper.UserMapper;
import com.ilmiogarage.model.entity.User;
import com.ilmiogarage.model.entity.UserSubscription;
import com.ilmiogarage.repository.UserRepository;
import com.ilmiogarage.repository.UserSubscriptionRepository;
import com.ilmiogarage.security.GoogleTokenVerifier;
import com.ilmiogarage.security.GoogleUserInfo;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class UserService {

    private static final Logger log = LoggerFactory.getLogger(UserService.class);

    private final UserRepository userRepository;
    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final GoogleTokenVerifier googleTokenVerifier;
    private final UserSubscriptionRepository userSubscriptionRepository;
    private final EmailService emailService;
    private final EntityManager entityManager;
    private final TransactionTemplate transactionTemplate;

    public UserService(
            UserRepository userRepository,
            UserMapper userMapper,
            PasswordEncoder passwordEncoder,
            GoogleTokenVerifier googleTokenVerifier,
            UserSubscriptionRepository userSubscriptionRepository,
            EmailService emailService,
            EntityManager entityManager,
            TransactionTemplate transactionTemplate) {
        this.userRepository = userRepository;
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.googleTokenVerifier = googleTokenVerifier;
        this.userSubscriptionRepository = userSubscriptionRepository;
        this.emailService = emailService;
        this.entityManager = entityManager;
        this.transactionTemplate = transactionTemplate;
    }

    @Transactional(readOnly = true)
    public UserResponse getProfile(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Utente non trovato."));
        return userMapper.toResponse(user);
    }

    @Transactional
    public UserResponse updateProfile(UUID userId, UpdateUserRequest request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Utente non trovato."));

        if (request.name() != null && !request.name().isBlank()) {
            user.setName(request.name().trim());
        }

        if (request.email() != null && !request.email().isBlank()) {
            String newEmail = request.email().trim().toLowerCase();
            if (!newEmail.equalsIgnoreCase(user.getEmail())) {
                Optional<User> existingUser = userRepository.findByEmail(newEmail);
                if (existingUser.isPresent() && !existingUser.get().getId().equals(userId)) {
                    log.warn("Update profile failed: email {} already in use", newEmail);
                    throw new EmailAlreadyExistsException("L'indirizzo email '" + newEmail + "' è già registrato.");
                }
                user.setEmail(newEmail);
            }
        }

        User updatedUser = userRepository.save(user);
        log.info("Profile updated for user: {}", userId);
        return userMapper.toResponse(updatedUser);
    }

    /**
     * Elimina definitivamente l'account dell'utente autenticato previa verifica dell'identità
     * e conferma esplicita in presenza di abbonamenti Google Play con rinnovo automatico attivo.
     */
    public DeleteAccountResponse deleteAccount(UUID userId, DeleteAccountRequest request) {
        if (userId == null) {
            throw new UnauthorizedException("Utente non autenticato.");
        }

        DeletionOutcome outcome = transactionTemplate.execute(status -> {
            User user = userRepository.findByIdForUpdate(userId)
                    .orElseThrow(() -> new UnauthorizedException("Utente non trovato."));

            verifyIdentity(user, request);

            List<UserSubscription> activeSubs = userSubscriptionRepository.findActiveSubscriptions(
                    userId, SubscriptionService.ELIGIBLE_SUBSCRIPTION_STATUSES, Instant.now());

            boolean hasActiveAutoRenewingGoogleSub = activeSubs.stream()
                    .anyMatch(sub -> "GOOGLE_PLAY".equalsIgnoreCase(sub.getProvider()) && sub.isAutoRenewing());

            if (hasActiveAutoRenewingGoogleSub
                    && (request == null || !request.confirmActiveSubscriptionCancellationWarning())) {
                throw new SubscriptionConfirmationRequiredException(
                        "Hai un abbonamento Google Play attivo con rinnovo automatico. "
                        + "L'eliminazione dell'account MyGarage non annulla automaticamente l'abbonamento su Google Play Store. "
                        + "Conferma la presa visione per procedere.");
            }

            String email = user.getEmail();
            String name = user.getName();

            userRepository.delete(user);
            entityManager.flush();
            entityManager.clear();

            log.info("Account deleted permanently for user: {}", userId);
            return new DeletionOutcome(
                    DeleteAccountResponse.deleted(hasActiveAutoRenewingGoogleSub),
                    email,
                    name
            );
        });

        if (outcome == null) {
            throw new IllegalStateException("Esito nullo durante l'eliminazione dell'account.");
        }

        try {
            emailService.sendAccountDeletionConfirmationEmail(outcome.email(), outcome.name());
        } catch (Exception ex) {
            log.warn("Account {} eliminato, ma invio email di conferma fallito: {}", userId, ex.getMessage());
        }

        return outcome.response();
    }

    private void verifyIdentity(User user, DeleteAccountRequest request) {
        if (user.getPasswordHash() != null) {
            if (request == null || request.password() == null || request.password().isBlank()
                    || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
                log.warn("Delete account rejected: invalid password for user {}", user.getId());
                throw new UnauthorizedException("Credenziali non valide.");
            }
            return;
        }

        if (user.getGoogleSub() != null) {
            if (request == null || request.googleIdToken() == null || request.googleIdToken().isBlank()) {
                log.warn("Delete account rejected: missing Google ID token for user {}", user.getId());
                throw new UnauthorizedException("Token Google mancante o non valido.");
            }
            GoogleUserInfo googleUser = googleTokenVerifier.verify(request.googleIdToken());
            if (!user.getGoogleSub().equals(googleUser.sub())) {
                log.warn("Delete account rejected: Google subject mismatch for user {}", user.getId());
                throw new UnauthorizedException("L'identità Google fornita non corrisponde all'account autenticato.");
            }
            return;
        }

        throw new UnauthorizedException("Impossibile verificare l'identità dell'account.");
    }

    private record DeletionOutcome(DeleteAccountResponse response, String email, String name) {
    }
}
