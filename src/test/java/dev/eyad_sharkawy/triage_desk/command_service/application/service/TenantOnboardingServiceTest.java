package dev.eyad_sharkawy.triage_desk.command_service.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.eyad_sharkawy.triage_desk.command_service.application.dto.PendingOnboardingResponse;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.PendingTenantOnboarding;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.TenantOnboardingRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.TenantOnboardingResponse;
import dev.eyad_sharkawy.triage_desk.command_service.application.exception.InvalidOnboardingTokenException;
import dev.eyad_sharkawy.triage_desk.command_service.application.exception.OnboardingNotificationException;
import dev.eyad_sharkawy.triage_desk.command_service.application.exception.OnboardingVerificationInProgressException;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.config.OnboardingProperties;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.onboarding.PendingOnboardingStore;
import dev.eyad_sharkawy.triage_desk.command_service.repository.TenantRepository;
import dev.eyad_sharkawy.triage_desk.common.events.TenantVerificationRequestedEvent;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TenantOnboardingServiceTest {

    @Mock private TenantRepository tenantRepository;
    @Mock private PendingOnboardingStore pendingOnboardingStore;
    @Mock private OnboardingNotificationService notificationService;
    @Mock private TenantProvisioningService tenantProvisioningService;

    @Captor private ArgumentCaptor<PendingTenantOnboarding> pendingCaptor;
    @Captor private ArgumentCaptor<TenantVerificationRequestedEvent> eventCaptor;

    private TenantOnboardingService onboardingService;

    @BeforeEach
    void setUp() {
        OnboardingProperties properties =
                new OnboardingProperties(
                        Duration.ofMinutes(20),
                        Duration.ofSeconds(30),
                        "http://localhost:4200/onboarding/verify",
                        "triage-desk.command.notifications",
                        "/triage-desk");
        onboardingService =
                new TenantOnboardingService(
                        tenantRepository,
                        pendingOnboardingStore,
                        notificationService,
                        tenantProvisioningService,
                        properties);
    }

    @Test
    void shouldStagePendingOnboardingInRedisAndDispatchVerificationEvent() {
        when(tenantRepository.existsBySlug(anyString())).thenReturn(false);

        TenantOnboardingRequest request =
                new TenantOnboardingRequest(
                        "Acme Support!!", "Owner@Acme.com ", "Jane", "Doe", "StrongPass123!");

        PendingOnboardingResponse response = onboardingService.initiateOnboarding(request);

        verify(pendingOnboardingStore).savePending(anyString(), pendingCaptor.capture());
        verify(notificationService).sendVerificationEmail(eventCaptor.capture());
        verify(tenantProvisioningService, never()).provisionVerifiedTenant(any());

        PendingTenantOnboarding staged = pendingCaptor.getValue();
        TenantVerificationRequestedEvent event = eventCaptor.getValue();

        assertThat(staged.tenantName()).isEqualTo("Acme Support!!");
        assertThat(staged.ownerEmail()).isEqualTo("owner@acme.com");
        assertThat(staged.firstName()).isEqualTo("Jane");
        assertThat(staged.lastName()).isEqualTo("Doe");
        assertThat(staged.tenantSlug()).startsWith("tenant_acme_support_");
        assertThat(staged.tenantSlug().length()).isLessThanOrEqualTo(100);

        assertThat(event.recipientEmail()).isEqualTo("owner@acme.com");
        assertThat(event.verificationLink())
                .isEqualTo(
                        "http://localhost:4200/onboarding/verify?token="
                                + event.verificationToken());
        assertThat(response.tenantSlug()).isEqualTo(staged.tenantSlug());
        assertThat(response.ownerEmail()).isEqualTo("owner@acme.com");
    }

    @Test
    void shouldCleanupPendingTokenWhenNotificationDispatchFails() {
        when(tenantRepository.existsBySlug(anyString())).thenReturn(false);
        doThrow(new OnboardingNotificationException("Kafka down", new RuntimeException()))
                .when(notificationService)
                .sendVerificationEmail(any());

        TenantOnboardingRequest request =
                new TenantOnboardingRequest(
                        "Acme Corp", "owner@acme.com", "Jane", "Doe", "StrongPass123!");

        assertThatThrownBy(() -> onboardingService.initiateOnboarding(request))
                .isInstanceOf(OnboardingNotificationException.class);

        verify(pendingOnboardingStore).savePending(anyString(), any());
        verify(pendingOnboardingStore).deletePending(anyString());
    }

    @Test
    void shouldVerifyTokenProvisionTenantAndDeletePendingToken() {
        String token = "valid-token-123";
        PendingTenantOnboarding pending =
                new PendingTenantOnboarding(
                        "Acme Corp",
                        "tenant_acme_123456",
                        "owner@acme.com",
                        "Jane",
                        "Doe",
                        "StrongPass123!",
                        Instant.now());
        TenantOnboardingResponse expectedResponse =
                new TenantOnboardingResponse(
                        UUID.randomUUID(),
                        "Acme Corp",
                        "tenant_acme_123456",
                        UUID.randomUUID(),
                        "owner@acme.com",
                        "/triage-desk/tenant_acme_123456");

        when(pendingOnboardingStore.acquireVerificationLock(token)).thenReturn(true);
        when(pendingOnboardingStore.findPending(token)).thenReturn(Optional.of(pending));
        when(tenantProvisioningService.provisionVerifiedTenant(pending))
                .thenReturn(expectedResponse);

        TenantOnboardingResponse actual = onboardingService.verifyAndProvision(" " + token + " ");

        assertThat(actual).isEqualTo(expectedResponse);

        InOrder inOrder = inOrder(pendingOnboardingStore, tenantProvisioningService);
        inOrder.verify(pendingOnboardingStore).acquireVerificationLock(token);
        inOrder.verify(pendingOnboardingStore).findPending(token);
        inOrder.verify(tenantProvisioningService).provisionVerifiedTenant(pending);
        inOrder.verify(pendingOnboardingStore).deletePending(token);
        inOrder.verify(pendingOnboardingStore).releaseVerificationLock(token);
    }

    @Test
    void shouldThrowInvalidTokenWhenMissingInRedisAndStillReleaseLock() {
        when(pendingOnboardingStore.acquireVerificationLock("expired-tok")).thenReturn(true);
        when(pendingOnboardingStore.findPending("expired-tok")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> onboardingService.verifyAndProvision("expired-tok"))
                .isInstanceOf(InvalidOnboardingTokenException.class);

        verify(tenantProvisioningService, never()).provisionVerifiedTenant(any());
        verify(pendingOnboardingStore, never()).deletePending(anyString());
        verify(pendingOnboardingStore).releaseVerificationLock("expired-tok");
    }

    @Test
    void shouldThrowConflictWhenVerificationLockAlreadyHeld() {
        when(pendingOnboardingStore.acquireVerificationLock("busy-tok")).thenReturn(false);

        assertThatThrownBy(() -> onboardingService.verifyAndProvision("busy-tok"))
                .isInstanceOf(OnboardingVerificationInProgressException.class);

        verify(pendingOnboardingStore, never()).findPending(anyString());
        verify(pendingOnboardingStore, never()).releaseVerificationLock(anyString());
    }

    @Test
    void shouldKeepPendingTokenIfProvisioningFailsAndReleaseLock() {
        PendingTenantOnboarding pending =
                new PendingTenantOnboarding(
                        "Acme Corp",
                        "tenant_acme_123456",
                        "owner@acme.com",
                        "Jane",
                        "Doe",
                        "StrongPass123!",
                        Instant.now());

        when(pendingOnboardingStore.acquireVerificationLock("tok-1")).thenReturn(true);
        when(pendingOnboardingStore.findPending("tok-1")).thenReturn(Optional.of(pending));
        when(tenantProvisioningService.provisionVerifiedTenant(pending))
                .thenThrow(new RuntimeException("Transient DB failure"));

        assertThatThrownBy(() -> onboardingService.verifyAndProvision("tok-1"))
                .isInstanceOf(RuntimeException.class);

        verify(pendingOnboardingStore, never()).deletePending("tok-1");
        verify(pendingOnboardingStore).releaseVerificationLock("tok-1");
    }
}
