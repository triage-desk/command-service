package dev.eyad_sharkawy.triage_desk.command_service.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.eyad_sharkawy.triage_desk.command_service.application.dto.PendingTenantOnboarding;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.TenantOnboardingResponse;
import dev.eyad_sharkawy.triage_desk.command_service.application.exception.InvalidOnboardingTokenException;
import dev.eyad_sharkawy.triage_desk.command_service.application.exception.OnboardingVerificationInProgressException;
import dev.eyad_sharkawy.triage_desk.command_service.application.service.TenantOnboardingService;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.OutboxEventEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.TenantEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.enums.OutboxEventStatus;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.idempotency.IdempotencyService;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.onboarding.PendingOnboardingStore;
import dev.eyad_sharkawy.triage_desk.command_service.repository.OutboxEventRepository;
import dev.eyad_sharkawy.triage_desk.command_service.repository.TenantRepository;
import dev.eyad_sharkawy.triage_desk.common.context.TenantContext;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.admin.client.resource.RoleMappingResource;
import org.keycloak.admin.client.resource.RoleResource;
import org.keycloak.admin.client.resource.RoleScopeResource;
import org.keycloak.admin.client.resource.RolesResource;
import org.keycloak.admin.client.resource.UserResource;
import org.keycloak.admin.client.resource.UsersResource;
import org.keycloak.representations.idm.RoleRepresentation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class ConcurrencyAndLockingIT extends AbstractCommandIntegrationTest {

    @Autowired private IdempotencyService idempotencyService;
    @Autowired private PendingOnboardingStore pendingOnboardingStore;
    @Autowired private TenantOnboardingService tenantOnboardingService;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private OutboxEventRepository outboxEventRepository;
    @Autowired private TransactionTemplate transactionTemplate;

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Should allow exactly one thread to acquire Redis idempotency lock under race")
    void shouldAcquireIdempotencyLockOnlyOnceUnderConcurrency() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String key = "race-" + UUID.randomUUID();
        int threads = 8;

        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger acquiredCount = new AtomicInteger(0);

        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(
                        executor.submit(
                                () -> {
                                    ready.countDown();
                                    start.await(5, TimeUnit.SECONDS);
                                    boolean acquired =
                                            idempotencyService.acquireLock(tenantId, key);
                                    if (acquired) {
                                        acquiredCount.incrementAndGet();
                                    }
                                    return acquired;
                                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            for (Future<Boolean> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        }

        assertThat(acquiredCount.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("Should allow exactly one thread to verify and provision a pending onboarding")
    void shouldProvisionTenantOnlyOnceUnderConcurrentVerification() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String slug = "tenant_race_" + suffix;
        String token = "verify-token-" + suffix;

        PendingTenantOnboarding pending =
                new PendingTenantOnboarding(
                        "Race Corp " + suffix,
                        slug,
                        "owner-" + suffix + "@example.com",
                        "Race",
                        "Owner",
                        "Str0ngPass!",
                        Instant.now());
        pendingOnboardingStore.savePending(token, pending);

        CountDownLatch keycloakEntered = new CountDownLatch(1);
        CountDownLatch releaseKeycloak = new CountDownLatch(1);
        stubKeycloakForProvisioning(keycloakEntered, releaseKeycloak);

        int threads = 6;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger rejectedCount = new AtomicInteger(0);

        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            List<Future<Void>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(
                        executor.submit(
                                (Callable<Void>)
                                        () -> {
                                            ready.countDown();
                                            start.await(5, TimeUnit.SECONDS);
                                            try {
                                                TenantOnboardingResponse response =
                                                        tenantOnboardingService.verifyAndProvision(
                                                                token);
                                                assertThat(response.tenantSlug()).isEqualTo(slug);
                                                successCount.incrementAndGet();
                                            } catch (OnboardingVerificationInProgressException
                                                    | InvalidOnboardingTokenException ex) {
                                                rejectedCount.incrementAndGet();
                                            }
                                            return null;
                                        }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(keycloakEntered.await(5, TimeUnit.SECONDS)).isTrue();
            await().atMost(Duration.ofSeconds(5)).until(() -> rejectedCount.get() == threads - 1);
            releaseKeycloak.countDown();

            for (Future<Void> future : futures) {
                future.get(15, TimeUnit.SECONDS);
            }
        }

        assertThat(successCount.get()).isEqualTo(1);
        assertThat(rejectedCount.get()).isEqualTo(threads - 1);
        assertThat(tenantRepository.existsBySlug(slug)).isTrue();
    }

    @Test
    @DisplayName("Should return disjoint outbox batches under FOR UPDATE SKIP LOCKED")
    void shouldReturnDisjointOutboxBatchesUnderSkipLocked() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        TenantEntity tenant =
                tenantRepository.saveAndFlush(
                        TenantEntity.builder()
                                .name("Outbox Tenant " + suffix)
                                .slug("tenant_outbox_" + suffix)
                                .build());
        UUID tenantId = tenant.getId();

        TenantContext.setTenantId(tenantId);
        List<UUID> seededIds =
                transactionTemplate.execute(
                        status -> {
                            List<UUID> ids = new ArrayList<>();
                            for (int i = 0; i < 4; i++) {
                                OutboxEventEntity saved =
                                        outboxEventRepository.save(
                                                OutboxEventEntity.builder()
                                                        .tenantId(tenantId)
                                                        .aggregateType("Ticket")
                                                        .aggregateId(UUID.randomUUID())
                                                        .eventType("ticket.created")
                                                        .payload("{\"index\":" + i + "}")
                                                        .status(OutboxEventStatus.PENDING)
                                                        .retryCount(0)
                                                        .build());
                                ids.add(saved.getId());
                            }
                            return ids;
                        });
        TenantContext.clear();
        assertThat(seededIds).hasSize(4);

        CountDownLatch tx1Locked = new CountDownLatch(1);
        CountDownLatch tx2Done = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<List<UUID>> tx1Future =
                    executor.submit(
                            () ->
                                    transactionTemplate.execute(
                                            status -> {
                                                List<UUID> ids =
                                                        outboxEventRepository
                                                                .findPendingEventsForProcessing(2)
                                                                .stream()
                                                                .map(OutboxEventEntity::getId)
                                                                .toList();
                                                tx1Locked.countDown();
                                                try {
                                                    tx2Done.await(10, TimeUnit.SECONDS);
                                                } catch (InterruptedException e) {
                                                    Thread.currentThread().interrupt();
                                                }
                                                return ids;
                                            }));

            assertThat(tx1Locked.await(5, TimeUnit.SECONDS)).isTrue();

            Future<List<UUID>> tx2Future =
                    executor.submit(
                            () -> {
                                try {
                                    return transactionTemplate.execute(
                                            status ->
                                                    outboxEventRepository
                                                            .findPendingEventsForProcessing(2)
                                                            .stream()
                                                            .map(OutboxEventEntity::getId)
                                                            .toList());
                                } finally {
                                    tx2Done.countDown();
                                }
                            });

            List<UUID> batch1 = tx1Future.get(15, TimeUnit.SECONDS);
            List<UUID> batch2 = tx2Future.get(15, TimeUnit.SECONDS);

            assertThat(batch1).hasSize(2);
            assertThat(batch2).hasSize(2);

            Set<UUID> combined = new HashSet<>(batch1);
            combined.addAll(batch2);
            assertThat(combined).hasSize(4);
        }
    }

    private void stubKeycloakForProvisioning(
            CountDownLatch keycloakEntered, CountDownLatch releaseKeycloak) {
        RealmResource realmResource = mock(RealmResource.class);
        UsersResource usersResource = mock(UsersResource.class);
        RolesResource rolesResource = mock(RolesResource.class);
        RoleResource roleResource = mock(RoleResource.class);
        UserResource userResource = mock(UserResource.class);
        RoleMappingResource roleMappingResource = mock(RoleMappingResource.class);
        RoleScopeResource roleScopeResource = mock(RoleScopeResource.class);

        when(keycloak.realm(anyString())).thenReturn(realmResource);
        when(realmResource.users()).thenReturn(usersResource);
        when(realmResource.roles()).thenReturn(rolesResource);
        when(rolesResource.get("TENANT_OWNER")).thenReturn(roleResource);
        when(roleResource.toRepresentation()).thenReturn(new RoleRepresentation());

        when(usersResource.create(any()))
                .thenAnswer(
                        invocation -> {
                            keycloakEntered.countDown();
                            releaseKeycloak.await(5, TimeUnit.SECONDS);
                            return Response.created(
                                            URI.create(
                                                    "http://localhost/users/" + UUID.randomUUID()))
                                    .build();
                        });
        when(usersResource.get(anyString())).thenReturn(userResource);
        when(userResource.roles()).thenReturn(roleMappingResource);
        when(roleMappingResource.realmLevel()).thenReturn(roleScopeResource);
    }
}
