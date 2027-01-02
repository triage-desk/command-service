package dev.eyad_sharkawy.triage_desk.command_service.application.service;

import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.UserEntity;
import dev.eyad_sharkawy.triage_desk.command_service.repository.UserRepository;
import dev.eyad_sharkawy.triage_desk.common.domain.UserRole;
import dev.eyad_sharkawy.triage_desk.common.exceptions.ResourceNotFoundException;
import dev.eyad_sharkawy.triage_desk.common.exceptions.TenantAccessDeniedException;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@NullMarked
@RequiredArgsConstructor
public class TenantUserResolver {

    private static final Set<UserRole> STAFF_ROLES =
            EnumSet.of(UserRole.SUPPORT_AGENT, UserRole.TENANT_ADMIN, UserRole.TENANT_OWNER);

    private final UserRepository userRepository;

    public UserEntity resolveCustomer(UUID tenantId, @Nullable String customerEmail, Jwt jwt) {
        if (customerEmail != null && !customerEmail.isBlank()) {
            String cleanEmail = sanitizeEmail(customerEmail);
            return userRepository
                    .findByTenantIdAndEmail(tenantId, cleanEmail)
                    .orElseThrow(
                            () ->
                                    new ResourceNotFoundException(
                                            "Customer not found with email: " + cleanEmail));
        }

        String keycloakId = requireSubject(jwt);
        return userRepository
                .findByKeycloakId(keycloakId)
                .orElseGet(() -> provisionCustomer(tenantId, keycloakId, jwt));
    }

    public UUID resolveStaffActorId(Jwt jwt) {
        String keycloakId = requireSubject(jwt);
        UserEntity actor =
                userRepository
                        .findByKeycloakId(keycloakId)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "Authenticated user not found in tenant"));
        if (!STAFF_ROLES.contains(actor.getRole())) {
            throw new TenantAccessDeniedException(
                    "Only staff members can perform this ticket action");
        }
        return Objects.requireNonNull(actor.getId(), "Actor user ID must not be null");
    }

    public UUID requireStaffAgentId(UUID agentId) {
        UserEntity agent =
                userRepository
                        .findById(agentId)
                        .orElseThrow(
                                () -> new ResourceNotFoundException("Agent not found: " + agentId));
        if (!STAFF_ROLES.contains(agent.getRole())) {
            throw new IllegalArgumentException("User " + agentId + " does not have a staff role");
        }
        return Objects.requireNonNull(agent.getId(), "Agent ID must not be null");
    }

    private UserEntity provisionCustomer(UUID tenantId, String keycloakId, Jwt jwt) {
        String email = extractEmailFromJwt(jwt);
        String firstName =
                jwt.getClaimAsString("given_name") != null
                        ? jwt.getClaimAsString("given_name")
                        : "Customer";
        String lastName =
                jwt.getClaimAsString("family_name") != null
                        ? jwt.getClaimAsString("family_name")
                        : "User";

        log.info(
                "Auto-provisioning customer user '{}' (keycloakId: {}) for tenant {}",
                email,
                keycloakId,
                tenantId);

        return userRepository.save(
                UserEntity.builder()
                        .tenantId(tenantId)
                        .keycloakId(keycloakId)
                        .email(email)
                        .firstName(firstName)
                        .lastName(lastName)
                        .role(UserRole.CUSTOMER_USER)
                        .build());
    }

    private String requireSubject(Jwt jwt) {
        String subject = jwt.getSubject();
        if (subject == null || subject.isBlank()) {
            throw new IllegalStateException("JWT subject (Keycloak ID) must not be null or blank");
        }
        return subject;
    }

    private String extractEmailFromJwt(Jwt jwt) {
        String email = jwt.getClaimAsString("email");
        if (email == null || email.isBlank()) {
            email = jwt.getClaimAsString("preferred_username");
        }
        if (email == null || email.isBlank()) {
            throw new IllegalStateException(
                    "JWT contains neither 'email' nor 'preferred_username' claim");
        }
        return sanitizeEmail(email);
    }

    private String sanitizeEmail(String rawEmail) {
        int colonIdx = rawEmail.indexOf(':');
        if (colonIdx != -1 && colonIdx < rawEmail.length() - 1) {
            return rawEmail.substring(colonIdx + 1).trim();
        }
        return rawEmail.trim();
    }
}
