package dev.eyad_sharkawy.triage_desk.command_service.application.service;

import dev.eyad_sharkawy.triage_desk.command_service.application.dto.PendingTenantOnboarding;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.TenantOnboardingResponse;
import dev.eyad_sharkawy.triage_desk.command_service.application.exception.TenantAlreadyExistsException;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.TenantEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.TenantSlaPolicyEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.UserEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.enums.UserRole;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.config.OnboardingProperties;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.config.SlaProperties;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.keycloak.exception.KeycloakUserCreationException;
import dev.eyad_sharkawy.triage_desk.command_service.repository.TenantRepository;
import dev.eyad_sharkawy.triage_desk.command_service.repository.TenantSlaPolicyRepository;
import dev.eyad_sharkawy.triage_desk.command_service.repository.UserRepository;
import dev.eyad_sharkawy.triage_desk.common.context.TenantContext;
import dev.eyad_sharkawy.triage_desk.common.domain.TicketPriority;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.core.Response;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.keycloak.admin.client.CreatedResponseUtil;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Transactional provisioning service invoked only after a tenant owner's email is verified. */
@Slf4j
@Service
@NullMarked
@RequiredArgsConstructor
public class TenantProvisioningService {

    private static final String OWNER_ROLE_NAME = "TENANT_OWNER";

    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;
    private final TenantSlaPolicyRepository slaPolicyRepository;
    private final EntityManager entityManager;
    private final Keycloak keycloak;
    private final SlaProperties slaProperties;
    private final OnboardingProperties onboardingProperties;

    @Value("${keycloak.realm}")
    private String realm;

    /**
     * Atomically persists the tenant, RLS-scoped owner user, default SLA policies, and provisions
     * the verified Keycloak account with compensating rollback on DB failure.
     */
    @Transactional
    public TenantOnboardingResponse provisionVerifiedTenant(PendingTenantOnboarding pending) {
        if (tenantRepository.existsBySlug(pending.tenantSlug())) {
            throw new TenantAlreadyExistsException(
                    "Tenant slug already exists: " + pending.tenantSlug());
        }

        TenantEntity tenant =
                TenantEntity.builder()
                        .name(pending.tenantName())
                        .slug(pending.tenantSlug())
                        .build();
        tenant = tenantRepository.saveAndFlush(tenant);
        UUID tenantId = Objects.requireNonNull(tenant.getId(), "Saved tenant ID must not be null");

        String keycloakUserId = null;
        TenantContext.setTenantId(tenantId);
        try {
            entityManager
                    .createNativeQuery("SELECT set_config('app.current_tenant', :tenantId, true)")
                    .setParameter("tenantId", tenantId.toString())
                    .getSingleResult();

            seedDefaultSlaPolicies(tenantId);

            keycloakUserId = provisionKeycloakUser(tenantId, pending);

            UserEntity ownerUser =
                    UserEntity.builder()
                            .tenantId(tenantId)
                            .keycloakId(keycloakUserId)
                            .email(pending.ownerEmail())
                            .firstName(pending.firstName())
                            .lastName(pending.lastName())
                            .role(UserRole.TENANT_OWNER)
                            .build();
            ownerUser = userRepository.save(ownerUser);

            UUID ownerUserId =
                    Objects.requireNonNull(ownerUser.getId(), "Saved user ID must not be null");

            String workspaceUrl =
                    onboardingProperties.workspacePathPrefix() + "/" + tenant.getSlug();

            log.info(
                    "Provisioned verified tenant '{}' ({}) with owner user '{}'",
                    tenant.getSlug(),
                    tenantId,
                    ownerUserId);

            return new TenantOnboardingResponse(
                    tenantId,
                    tenant.getName(),
                    tenant.getSlug(),
                    ownerUserId,
                    ownerUser.getEmail(),
                    workspaceUrl);
        } catch (RuntimeException ex) {
            if (keycloakUserId != null) {
                deleteKeycloakUserQuietly(keycloakUserId);
            }
            throw ex;
        } finally {
            TenantContext.clear();
        }
    }

    private void seedDefaultSlaPolicies(UUID tenantId) {
        List<TenantSlaPolicyEntity> defaults =
                Arrays.stream(TicketPriority.values())
                        .map(
                                priority ->
                                        TenantSlaPolicyEntity.builder()
                                                .tenantId(tenantId)
                                                .priority(priority)
                                                .durationHours(slaProperties.getHoursFor(priority))
                                                .build())
                        .toList();
        slaPolicyRepository.saveAll(defaults);
    }

    private String provisionKeycloakUser(UUID tenantId, PendingTenantOnboarding pending) {
        String username = pending.tenantSlug() + ":" + pending.ownerEmail();

        UserRepresentation user = new UserRepresentation();
        user.setUsername(username);
        user.setEmail(pending.ownerEmail());
        user.setFirstName(pending.firstName());
        user.setLastName(pending.lastName());
        user.setEnabled(true);
        user.setEmailVerified(true);
        user.setRequiredActions(List.of());
        user.setAttributes(
                Map.of(
                        "tenant_id",
                        List.of(tenantId.toString()),
                        "tenant_slug",
                        List.of(pending.tenantSlug())));

        CredentialRepresentation credential = new CredentialRepresentation();
        credential.setType(CredentialRepresentation.PASSWORD);
        credential.setValue(pending.password());
        credential.setTemporary(false);
        user.setCredentials(List.of(credential));

        RealmResource realmResource = keycloak.realm(realm);
        String keycloakUserId;
        try (Response response = realmResource.users().create(user)) {
            if (response.getStatus() != 201) {
                throw new KeycloakUserCreationException(
                        "Failed to create Keycloak user: status=" + response.getStatus());
            }
            keycloakUserId = CreatedResponseUtil.getCreatedId(response);
        } catch (KeycloakUserCreationException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new KeycloakUserCreationException(
                    "Failed to create Keycloak user due to identity provider error", ex);
        }

        try {
            RoleRepresentation ownerRole =
                    realmResource.roles().get(OWNER_ROLE_NAME).toRepresentation();
            realmResource.users().get(keycloakUserId).roles().realmLevel().add(List.of(ownerRole));
            return keycloakUserId;
        } catch (RuntimeException ex) {
            deleteKeycloakUserQuietly(keycloakUserId);
            throw new KeycloakUserCreationException(
                    "Failed to assign TENANT_OWNER role in Keycloak", ex);
        }
    }

    private void deleteKeycloakUserQuietly(String keycloakUserId) {
        try {
            keycloak.realm(realm).users().delete(keycloakUserId);
            log.warn(
                    "Compensated failed DB provisioning by deleting Keycloak user {}",
                    keycloakUserId);
        } catch (RuntimeException ex) {
            log.error(
                    "Failed to compensate Keycloak user {} after provisioning error",
                    keycloakUserId,
                    ex);
        }
    }
}
