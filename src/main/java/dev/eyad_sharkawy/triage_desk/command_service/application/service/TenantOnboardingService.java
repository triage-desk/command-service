package dev.eyad_sharkawy.triage_desk.command_service.application.service;

import dev.eyad_sharkawy.triage_desk.command_service.application.dto.PendingOnboardingResponse;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.PendingTenantOnboarding;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.TenantOnboardingRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.TenantOnboardingResponse;
import dev.eyad_sharkawy.triage_desk.command_service.application.exception.InvalidOnboardingTokenException;
import dev.eyad_sharkawy.triage_desk.command_service.application.exception.OnboardingVerificationInProgressException;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.config.OnboardingProperties;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.onboarding.PendingOnboardingStore;
import dev.eyad_sharkawy.triage_desk.command_service.repository.TenantRepository;
import dev.eyad_sharkawy.triage_desk.common.events.TenantVerificationRequestedEvent;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Orchestrates strict verify-before-create tenant onboarding: stores pending payloads in Redis,
 * triggers verification emails via notification service, and delegates DB/Keycloak provisioning
 * only after email verification.
 */
@Slf4j
@Service
@NullMarked
@RequiredArgsConstructor
public class TenantOnboardingService {

    private static final int TOKEN_BYTE_LENGTH = 32;
    private static final int MAX_BASE_SLUG_LENGTH = 86;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final TenantRepository tenantRepository;
    private final PendingOnboardingStore pendingOnboardingStore;
    private final OnboardingNotificationService notificationService;
    private final TenantProvisioningService tenantProvisioningService;
    private final OnboardingProperties onboardingProperties;

    /**
     * Initiates tenant onboarding by staging the request in Redis and dispatching a verification
     * notification without creating database or Keycloak records yet.
     */
    public PendingOnboardingResponse initiateOnboarding(TenantOnboardingRequest request) {
        String tenantName = request.tenantName().trim();
        String ownerEmail = request.ownerEmail().trim().toLowerCase(Locale.ROOT);
        String firstName = request.firstName().trim();
        String lastName = request.lastName().trim();
        String tenantSlug = generateTenantSlug(tenantName);

        String token = generateVerificationToken();
        Instant now = Instant.now();
        Instant expiresAt = now.plus(onboardingProperties.verificationTtl());

        PendingTenantOnboarding pending =
                new PendingTenantOnboarding(
                        tenantName,
                        tenantSlug,
                        ownerEmail,
                        firstName,
                        lastName,
                        request.password(),
                        now);

        pendingOnboardingStore.savePending(token, pending);

        String verificationLink =
                UriComponentsBuilder.fromUriString(onboardingProperties.verificationBaseUrl())
                        .queryParam("token", token)
                        .toUriString();

        TenantVerificationRequestedEvent event =
                new TenantVerificationRequestedEvent(
                        UUID.randomUUID().toString(),
                        tenantName,
                        tenantSlug,
                        ownerEmail,
                        firstName,
                        lastName,
                        token,
                        verificationLink,
                        now,
                        expiresAt);

        try {
            notificationService.sendVerificationEmail(event);
        } catch (RuntimeException ex) {
            pendingOnboardingStore.deletePending(token);
            throw ex;
        }

        log.info(
                "Initiated pending onboarding for slug '{}' (expiresAt={})", tenantSlug, expiresAt);

        return new PendingOnboardingResponse(
                "Verification email sent. Please confirm your email before the link expires.",
                tenantSlug,
                ownerEmail,
                expiresAt);
    }

    /**
     * Validates a verification token from Redis, provisions the tenant in PostgreSQL and Keycloak,
     * and consumes the pending token only once provisioning succeeds.
     */
    public TenantOnboardingResponse verifyAndProvision(String rawToken) {
        String token = rawToken.trim();
        if (token.isEmpty()) {
            throw new InvalidOnboardingTokenException(
                    "Invalid or expired onboarding verification token");
        }

        if (!pendingOnboardingStore.acquireVerificationLock(token)) {
            throw new OnboardingVerificationInProgressException(
                    "Onboarding verification is already in progress for this token");
        }

        try {
            PendingTenantOnboarding pending =
                    pendingOnboardingStore
                            .findPending(token)
                            .orElseThrow(
                                    () ->
                                            new InvalidOnboardingTokenException(
                                                    "Invalid or expired onboarding verification"
                                                            + " token"));

            TenantOnboardingResponse response =
                    tenantProvisioningService.provisionVerifiedTenant(pending);

            pendingOnboardingStore.deletePending(token);
            return response;
        } finally {
            pendingOnboardingStore.releaseVerificationLock(token);
        }
    }

    private String generateVerificationToken() {
        byte[] randomBytes = new byte[TOKEN_BYTE_LENGTH];
        SECURE_RANDOM.nextBytes(randomBytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
    }

    private String generateTenantSlug(String name) {
        String baseSlug =
                name.toLowerCase(Locale.ROOT)
                        .replaceAll("[^a-z0-9]", "_")
                        .replaceAll("_+", "_")
                        .replaceAll("^_", "")
                        .replaceAll("_$", "");

        if (baseSlug.isBlank()) {
            baseSlug = "workspace";
        }
        if (baseSlug.length() > MAX_BASE_SLUG_LENGTH) {
            baseSlug = baseSlug.substring(0, MAX_BASE_SLUG_LENGTH).replaceAll("_$", "");
        }

        String tenantSlug;
        do {
            String suffix = UUID.randomUUID().toString().substring(0, 6);
            tenantSlug = "tenant_" + baseSlug + "_" + suffix;
        } while (tenantRepository.existsBySlug(tenantSlug));

        return tenantSlug;
    }
}
