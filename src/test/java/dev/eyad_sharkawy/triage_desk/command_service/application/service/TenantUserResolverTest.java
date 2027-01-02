package dev.eyad_sharkawy.triage_desk.command_service.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.UserEntity;
import dev.eyad_sharkawy.triage_desk.command_service.repository.UserRepository;
import dev.eyad_sharkawy.triage_desk.common.domain.UserRole;
import dev.eyad_sharkawy.triage_desk.common.exceptions.ResourceNotFoundException;
import dev.eyad_sharkawy.triage_desk.common.exceptions.TenantAccessDeniedException;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.jwt.Jwt;

@ExtendWith(MockitoExtension.class)
class TenantUserResolverTest {

    @Mock private UserRepository userRepository;
    @Mock private Jwt jwt;

    private TenantUserResolver resolver;
    private final UUID tenantId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        resolver = new TenantUserResolver(userRepository);
    }

    @Test
    void shouldResolveCustomerByExplicitEmailWithPrefixStripped() {
        UserEntity customer =
                UserEntity.builder()
                        .id(userId)
                        .tenantId(tenantId)
                        .keycloakId("kc-1")
                        .email("john@acme.com")
                        .firstName("John")
                        .lastName("Doe")
                        .role(UserRole.CUSTOMER_USER)
                        .build();
        when(userRepository.findByTenantIdAndEmail(tenantId, "john@acme.com"))
                .thenReturn(Optional.of(customer));

        UserEntity result = resolver.resolveCustomer(tenantId, "acme:john@acme.com", jwt);

        assertThat(result).isSameAs(customer);
    }

    @Test
    void shouldThrowWhenExplicitCustomerEmailNotFound() {
        when(userRepository.findByTenantIdAndEmail(tenantId, "missing@acme.com"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> resolver.resolveCustomer(tenantId, "missing@acme.com", jwt))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("missing@acme.com");
    }

    @Test
    void shouldJitProvisionCustomerFromJwtPreferredUsername() {
        when(jwt.getSubject()).thenReturn("kc-new");
        when(jwt.getClaimAsString("email")).thenReturn(null);
        when(jwt.getClaimAsString("preferred_username")).thenReturn("acme:new@acme.com");
        when(jwt.getClaimAsString("given_name")).thenReturn("New");
        when(jwt.getClaimAsString("family_name")).thenReturn("User");
        when(userRepository.findByKeycloakId("kc-new")).thenReturn(Optional.empty());
        when(userRepository.save(any(UserEntity.class)))
                .thenAnswer(
                        inv -> {
                            UserEntity saved = inv.getArgument(0);
                            saved.setId(userId);
                            return saved;
                        });

        UserEntity result = resolver.resolveCustomer(tenantId, null, jwt);

        assertThat(result.getEmail()).isEqualTo("new@acme.com");
        assertThat(result.getRole()).isEqualTo(UserRole.CUSTOMER_USER);
        verify(userRepository).save(any(UserEntity.class));
    }

    @Test
    void shouldThrowWhenJwtSubjectOrEmailMissingDuringJitProvisioning() {
        when(jwt.getSubject()).thenReturn("  ");
        assertThatThrownBy(() -> resolver.resolveCustomer(tenantId, null, jwt))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("subject");

        when(jwt.getSubject()).thenReturn("kc-no-email");
        when(userRepository.findByKeycloakId("kc-no-email")).thenReturn(Optional.empty());
        when(jwt.getClaimAsString("email")).thenReturn(null);
        when(jwt.getClaimAsString("preferred_username")).thenReturn(null);

        assertThatThrownBy(() -> resolver.resolveCustomer(tenantId, null, jwt))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("email");
    }

    @Test
    void shouldResolveStaffActorIdForStaffRolesAndRejectCustomers() {
        when(jwt.getSubject()).thenReturn("kc-staff");
        UserEntity agent =
                UserEntity.builder()
                        .id(userId)
                        .tenantId(tenantId)
                        .keycloakId("kc-staff")
                        .email("agent@acme.com")
                        .firstName("Agent")
                        .lastName("One")
                        .role(UserRole.SUPPORT_AGENT)
                        .build();
        when(userRepository.findByKeycloakId("kc-staff")).thenReturn(Optional.of(agent));

        assertThat(resolver.resolveStaffActorId(jwt)).isEqualTo(userId);

        agent.setRole(UserRole.CUSTOMER_USER);
        assertThatThrownBy(() -> resolver.resolveStaffActorId(jwt))
                .isInstanceOf(TenantAccessDeniedException.class)
                .hasMessageContaining("staff");

        when(userRepository.findByKeycloakId("kc-staff")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> resolver.resolveStaffActorId(jwt))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void shouldRequireStaffAgentIdAndRejectNonStaffOrMissing() {
        UserEntity admin =
                UserEntity.builder()
                        .id(userId)
                        .tenantId(tenantId)
                        .keycloakId("kc-admin")
                        .email("admin@acme.com")
                        .firstName("Admin")
                        .lastName("One")
                        .role(UserRole.TENANT_ADMIN)
                        .build();
        when(userRepository.findById(userId)).thenReturn(Optional.of(admin));

        assertThat(resolver.requireStaffAgentId(userId)).isEqualTo(userId);

        admin.setRole(UserRole.CUSTOMER_USER);
        assertThatThrownBy(() -> resolver.requireStaffAgentId(userId))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("staff role");

        UUID missingId = UUID.randomUUID();
        when(userRepository.findById(missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> resolver.requireStaffAgentId(missingId))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
