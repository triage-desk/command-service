package dev.eyad_sharkawy.triage_desk.command_service.integration;

import static org.assertj.core.api.Assertions.assertThat;

import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.TenantEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.TenantSlaPolicyEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.TicketEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.UserEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.enums.UserRole;
import dev.eyad_sharkawy.triage_desk.command_service.repository.TenantRepository;
import dev.eyad_sharkawy.triage_desk.command_service.repository.TenantSlaPolicyRepository;
import dev.eyad_sharkawy.triage_desk.command_service.repository.TicketRepository;
import dev.eyad_sharkawy.triage_desk.command_service.repository.UserRepository;
import dev.eyad_sharkawy.triage_desk.common.context.TenantContext;
import dev.eyad_sharkawy.triage_desk.common.domain.TicketPriority;
import dev.eyad_sharkawy.triage_desk.common.domain.TicketStatus;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class PostgresRlsAndFlywayIT extends AbstractCommandIntegrationTest {

    @Autowired private Flyway flyway;
    @Autowired private RlsTransactionHelper rlsTransactionHelper;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private TicketRepository ticketRepository;
    @Autowired private TenantSlaPolicyRepository slaPolicyRepository;

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Should apply Flyway migrations and enforce PostgreSQL RLS across tenants")
    void shouldEnforceRlsAcrossTenantsAndPoolConnections() {
        assertThat(flyway.info().applied()).hasSizeGreaterThanOrEqualTo(2);

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UUID tenantAId = createTenant("Tenant A " + suffix, "tenant_a_" + suffix);
        UUID tenantBId = createTenant("Tenant B " + suffix, "tenant_b_" + suffix);

        seedTenantData(tenantAId, "alice@" + suffix + ".example.com", "Tenant A Subject");
        seedTenantData(tenantBId, "bob@" + suffix + ".example.com", "Tenant B Subject");

        // Query scoped to Tenant A
        TenantContext.setTenantId(tenantAId);
        rlsTransactionHelper.execute(
                () -> {
                    List<TicketEntity> tickets = ticketRepository.findAll();
                    List<UserEntity> users = userRepository.findAll();
                    List<TenantSlaPolicyEntity> policies = slaPolicyRepository.findAll();

                    assertThat(tickets)
                            .isNotEmpty()
                            .allMatch(t -> t.getTenantId().equals(tenantAId));
                    assertThat(users).isNotEmpty().allMatch(u -> u.getTenantId().equals(tenantAId));
                    assertThat(policies)
                            .hasSize(1)
                            .allMatch(p -> p.getTenantId().equals(tenantAId));
                });
        TenantContext.clear();

        // Switch to Tenant B on subsequent transactions (reusing HikariCP connection)
        TenantContext.setTenantId(tenantBId);
        rlsTransactionHelper.execute(
                () -> {
                    List<TicketEntity> tickets = ticketRepository.findAll();
                    List<UserEntity> users = userRepository.findAll();
                    List<TenantSlaPolicyEntity> policies = slaPolicyRepository.findAll();

                    assertThat(tickets)
                            .isNotEmpty()
                            .allMatch(t -> t.getTenantId().equals(tenantBId));
                    assertThat(users).isNotEmpty().allMatch(u -> u.getTenantId().equals(tenantBId));
                    assertThat(policies)
                            .hasSize(1)
                            .allMatch(p -> p.getTenantId().equals(tenantBId));
                });
        TenantContext.clear();

        // Query without TenantContext must return 0 rows on RLS-enforced tables
        rlsTransactionHelper.execute(
                () -> {
                    assertThat(ticketRepository.findAll()).isEmpty();
                    assertThat(userRepository.findAll()).isEmpty();
                    assertThat(slaPolicyRepository.findAll()).isEmpty();
                });
    }

    private UUID createTenant(String name, String slug) {
        TenantEntity tenant =
                tenantRepository.saveAndFlush(TenantEntity.builder().name(name).slug(slug).build());
        return tenant.getId();
    }

    private void seedTenantData(UUID tenantId, String email, String subject) {
        TenantContext.setTenantId(tenantId);
        try {
            rlsTransactionHelper.execute(
                    () -> {
                        UserEntity user =
                                userRepository.save(
                                        UserEntity.builder()
                                                .tenantId(tenantId)
                                                .keycloakId("kc-" + UUID.randomUUID())
                                                .email(email)
                                                .firstName("Test")
                                                .lastName("User")
                                                .role(UserRole.CUSTOMER_USER)
                                                .build());

                        ticketRepository.save(
                                TicketEntity.builder()
                                        .tenantId(tenantId)
                                        .customerId(user.getId())
                                        .customerEmail(email)
                                        .subject(subject)
                                        .description("RLS isolation check")
                                        .priority(TicketPriority.HIGH)
                                        .status(TicketStatus.OPEN)
                                        .slaDueAt(Instant.now().plus(8, ChronoUnit.HOURS))
                                        .build());

                        slaPolicyRepository.save(
                                TenantSlaPolicyEntity.builder()
                                        .tenantId(tenantId)
                                        .priority(TicketPriority.HIGH)
                                        .durationHours(8)
                                        .build());
                    });
        } finally {
            TenantContext.clear();
        }
    }
}
