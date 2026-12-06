package dev.eyad_sharkawy.triage_desk.command_service.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.eyad_sharkawy.triage_desk.command_service.application.dto.PendingTenantOnboarding;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.TenantOnboardingResponse;
import dev.eyad_sharkawy.triage_desk.command_service.application.exception.TenantAlreadyExistsException;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.TenantEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.TenantSlaPolicyEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.UserEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.enums.UserRole;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.config.OnboardingProperties;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.config.SlaProperties;
import dev.eyad_sharkawy.triage_desk.command_service.repository.TenantRepository;
import dev.eyad_sharkawy.triage_desk.command_service.repository.TenantSlaPolicyRepository;
import dev.eyad_sharkawy.triage_desk.command_service.repository.UserRepository;
import dev.eyad_sharkawy.triage_desk.common.context.TenantContext;
import dev.eyad_sharkawy.triage_desk.common.domain.TicketPriority;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.admin.client.resource.RoleMappingResource;
import org.keycloak.admin.client.resource.RoleResource;
import org.keycloak.admin.client.resource.RoleScopeResource;
import org.keycloak.admin.client.resource.RolesResource;
import org.keycloak.admin.client.resource.UserResource;
import org.keycloak.admin.client.resource.UsersResource;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class TenantProvisioningServiceTest {

    @Mock private TenantRepository tenantRepository;
    @Mock private UserRepository userRepository;
    @Mock private TenantSlaPolicyRepository slaPolicyRepository;
    @Mock private EntityManager entityManager;
    @Mock private Query rlsQuery;
    @Mock private Keycloak keycloak;
    @Mock private RealmResource realmResource;
    @Mock private UsersResource usersResource;
    @Mock private UserResource userResource;
    @Mock private RolesResource rolesResource;
    @Mock private RoleResource roleResource;
    @Mock private RoleMappingResource roleMappingResource;
    @Mock private RoleScopeResource roleScopeResource;

    @Captor private ArgumentCaptor<UserRepresentation> keycloakUserCaptor;
    @Captor private ArgumentCaptor<List<TenantSlaPolicyEntity>> slaListCaptor;
    @Captor private ArgumentCaptor<UserEntity> userEntityCaptor;

    private TenantProvisioningService provisioningService;

    @BeforeEach
    void setUp() {
        SlaProperties slaProperties =
                new SlaProperties(
                        Map.of(
                                TicketPriority.URGENT, 4,
                                TicketPriority.HIGH, 8,
                                TicketPriority.MEDIUM, 24,
                                TicketPriority.LOW, 48,
                                TicketPriority.NONE, 72));
        OnboardingProperties onboardingProperties =
                new OnboardingProperties(
                        Duration.ofMinutes(30),
                        Duration.ofSeconds(30),
                        "http://localhost:4200/onboarding/verify",
                        "triage-desk.command.notifications",
                        "/triage-desk");
        provisioningService =
                new TenantProvisioningService(
                        tenantRepository,
                        userRepository,
                        slaPolicyRepository,
                        entityManager,
                        keycloak,
                        slaProperties,
                        onboardingProperties);
        ReflectionTestUtils.setField(provisioningService, "realm", "triage-desk");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldProvisionTenantSlaPoliciesKeycloakUserAndOwnerUser() {
        UUID tenantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        String keycloakUserId = "kc-owner-uuid";

        PendingTenantOnboarding pending =
                new PendingTenantOnboarding(
                        "Acme Corp",
                        "tenant_acme_123456",
                        "owner@acme.com",
                        "Jane",
                        "Doe",
                        "StrongPass123!",
                        Instant.now());

        when(tenantRepository.existsBySlug("tenant_acme_123456")).thenReturn(false);
        when(tenantRepository.saveAndFlush(any(TenantEntity.class)))
                .thenReturn(
                        TenantEntity.builder()
                                .id(tenantId)
                                .name("Acme Corp")
                                .slug("tenant_acme_123456")
                                .build());

        when(entityManager.createNativeQuery(
                        "SELECT set_config('app.current_tenant', :tenantId, true)"))
                .thenReturn(rlsQuery);
        when(rlsQuery.setParameter("tenantId", tenantId.toString())).thenReturn(rlsQuery);
        when(rlsQuery.getSingleResult()).thenReturn(tenantId.toString());

        when(keycloak.realm("triage-desk")).thenReturn(realmResource);
        when(realmResource.users()).thenReturn(usersResource);

        Response createdResponse = mock(Response.class);
        when(createdResponse.getStatus()).thenReturn(201);
        when(createdResponse.getStatusInfo()).thenReturn(Response.Status.CREATED);
        when(createdResponse.getLocation())
                .thenReturn(
                        URI.create(
                                "http://localhost:8080/admin/realms/triage-desk/users/"
                                        + keycloakUserId));
        when(usersResource.create(any(UserRepresentation.class))).thenReturn(createdResponse);

        when(realmResource.roles()).thenReturn(rolesResource);
        RoleRepresentation ownerRole = new RoleRepresentation("TENANT_OWNER", null, false);
        when(rolesResource.get("TENANT_OWNER")).thenReturn(roleResource);
        when(roleResource.toRepresentation()).thenReturn(ownerRole);
        when(usersResource.get(keycloakUserId)).thenReturn(userResource);
        when(userResource.roles()).thenReturn(roleMappingResource);
        when(roleMappingResource.realmLevel()).thenReturn(roleScopeResource);

        when(userRepository.save(any(UserEntity.class)))
                .thenReturn(
                        UserEntity.builder()
                                .id(ownerId)
                                .tenantId(tenantId)
                                .keycloakId(keycloakUserId)
                                .email("owner@acme.com")
                                .firstName("Jane")
                                .lastName("Doe")
                                .role(UserRole.TENANT_OWNER)
                                .build());

        TenantOnboardingResponse response = provisioningService.provisionVerifiedTenant(pending);

        assertThat(response.tenantId()).isEqualTo(tenantId);
        assertThat(response.tenantName()).isEqualTo("Acme Corp");
        assertThat(response.tenantSlug()).isEqualTo("tenant_acme_123456");
        assertThat(response.ownerUserId()).isEqualTo(ownerId);
        assertThat(response.ownerEmail()).isEqualTo("owner@acme.com");
        assertThat(response.workspaceUrl()).isEqualTo("/triage-desk/tenant_acme_123456");

        verify(slaPolicyRepository).saveAll(slaListCaptor.capture());
        assertThat(slaListCaptor.getValue()).hasSize(TicketPriority.values().length);

        verify(usersResource).create(keycloakUserCaptor.capture());
        UserRepresentation createdKcUser = keycloakUserCaptor.getValue();
        assertThat(createdKcUser.getUsername()).isEqualTo("tenant_acme_123456:owner@acme.com");
        assertThat(createdKcUser.isEmailVerified()).isTrue();
        assertThat(createdKcUser.getRequiredActions()).isEmpty();
        assertThat(createdKcUser.getAttributes().get("tenant_id"))
                .containsExactly(tenantId.toString());

        verify(roleScopeResource).add(List.of(ownerRole));

        verify(userRepository).save(userEntityCaptor.capture());
        assertThat(userEntityCaptor.getValue().getKeycloakId()).isEqualTo(keycloakUserId);
        assertThat(userEntityCaptor.getValue().getRole()).isEqualTo(UserRole.TENANT_OWNER);
        assertThat(TenantContext.getTenantId()).isNull();
    }

    @Test
    void shouldThrowWhenTenantSlugAlreadyExists() {
        PendingTenantOnboarding pending =
                new PendingTenantOnboarding(
                        "Acme Corp",
                        "tenant_acme_123456",
                        "owner@acme.com",
                        "Jane",
                        "Doe",
                        "StrongPass123!",
                        Instant.now());

        when(tenantRepository.existsBySlug("tenant_acme_123456")).thenReturn(true);

        assertThatThrownBy(() -> provisioningService.provisionVerifiedTenant(pending))
                .isInstanceOf(TenantAlreadyExistsException.class);

        verify(tenantRepository, never()).saveAndFlush(any());
        verify(slaPolicyRepository, never()).saveAll(anyList());
    }

    @Test
    void shouldCompensateKeycloakUserWhenDatabaseUserSaveFails() {
        UUID tenantId = UUID.randomUUID();
        String keycloakUserId = "kc-owner-uuid";

        PendingTenantOnboarding pending =
                new PendingTenantOnboarding(
                        "Acme Corp",
                        "tenant_acme_123456",
                        "owner@acme.com",
                        "Jane",
                        "Doe",
                        "StrongPass123!",
                        Instant.now());

        when(tenantRepository.existsBySlug("tenant_acme_123456")).thenReturn(false);
        when(tenantRepository.saveAndFlush(any(TenantEntity.class)))
                .thenReturn(
                        TenantEntity.builder()
                                .id(tenantId)
                                .name("Acme Corp")
                                .slug("tenant_acme_123456")
                                .build());

        when(entityManager.createNativeQuery(
                        "SELECT set_config('app.current_tenant', :tenantId, true)"))
                .thenReturn(rlsQuery);
        when(rlsQuery.setParameter("tenantId", tenantId.toString())).thenReturn(rlsQuery);
        when(rlsQuery.getSingleResult()).thenReturn(tenantId.toString());

        when(keycloak.realm("triage-desk")).thenReturn(realmResource);
        when(realmResource.users()).thenReturn(usersResource);

        Response createdResponse = mock(Response.class);
        when(createdResponse.getStatus()).thenReturn(201);
        when(createdResponse.getStatusInfo()).thenReturn(Response.Status.CREATED);
        when(createdResponse.getLocation())
                .thenReturn(
                        URI.create(
                                "http://localhost:8080/admin/realms/triage-desk/users/"
                                        + keycloakUserId));
        when(usersResource.create(any(UserRepresentation.class))).thenReturn(createdResponse);

        when(realmResource.roles()).thenReturn(rolesResource);
        when(rolesResource.get("TENANT_OWNER")).thenReturn(roleResource);
        when(roleResource.toRepresentation())
                .thenReturn(new RoleRepresentation("TENANT_OWNER", null, false));
        when(usersResource.get(keycloakUserId)).thenReturn(userResource);
        when(userResource.roles()).thenReturn(roleMappingResource);
        when(roleMappingResource.realmLevel()).thenReturn(roleScopeResource);

        when(userRepository.save(any(UserEntity.class)))
                .thenThrow(new RuntimeException("DB constraint failure"));

        assertThatThrownBy(() -> provisioningService.provisionVerifiedTenant(pending))
                .isInstanceOf(RuntimeException.class);

        verify(usersResource).delete(keycloakUserId);
        assertThat(TenantContext.getTenantId()).isNull();
    }
}
