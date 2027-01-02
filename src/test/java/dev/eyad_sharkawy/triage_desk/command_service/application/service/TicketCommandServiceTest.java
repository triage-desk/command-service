package dev.eyad_sharkawy.triage_desk.command_service.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import dev.eyad_sharkawy.triage_desk.command_service.application.dto.AssignTicketRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.CreateTicketRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.ResolveTicketRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.TicketResponse;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.UpdateTicketStatusRequest;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.TicketEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.UserEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.service.SlaCalculatorService;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.outbox.OutboxEventWriter;
import dev.eyad_sharkawy.triage_desk.command_service.repository.TicketRepository;
import dev.eyad_sharkawy.triage_desk.common.context.TenantContext;
import dev.eyad_sharkawy.triage_desk.common.domain.TicketPriority;
import dev.eyad_sharkawy.triage_desk.common.domain.TicketStatus;
import dev.eyad_sharkawy.triage_desk.common.domain.UserRole;
import dev.eyad_sharkawy.triage_desk.common.events.EventTypes;
import dev.eyad_sharkawy.triage_desk.common.events.TicketAssignedEvent;
import dev.eyad_sharkawy.triage_desk.common.events.TicketCreatedEvent;
import dev.eyad_sharkawy.triage_desk.common.events.TicketResolvedEvent;
import dev.eyad_sharkawy.triage_desk.common.events.TicketStatusUpdatedEvent;
import dev.eyad_sharkawy.triage_desk.common.exceptions.ResourceNotFoundException;
import dev.eyad_sharkawy.triage_desk.common.exceptions.TenantAccessDeniedException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.jwt.Jwt;

@ExtendWith(MockitoExtension.class)
class TicketCommandServiceTest {

    @Mock private TicketRepository ticketRepository;
    @Mock private TenantUserResolver userResolver;
    @Mock private SlaCalculatorService slaCalculatorService;
    @Mock private OutboxEventWriter outboxEventWriter;
    @Mock private Jwt jwt;

    @Captor private ArgumentCaptor<TicketEntity> ticketCaptor;

    private TicketCommandService ticketCommandService;

    private final UUID tenantId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID agentId = UUID.randomUUID();
    private final UUID ticketId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(tenantId);
        ticketCommandService =
                new TicketCommandService(
                        ticketRepository, userResolver, slaCalculatorService, outboxEventWriter);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Should create ticket and write TicketCreated outbox event")
    void shouldCreateTicketAndOutboxForExistingCustomer() {
        UserEntity existingCustomer =
                UserEntity.builder()
                        .id(userId)
                        .tenantId(tenantId)
                        .keycloakId("kc-user-123")
                        .email("customer@example.com")
                        .firstName("Jane")
                        .lastName("Doe")
                        .role(UserRole.CUSTOMER_USER)
                        .build();
        when(userResolver.resolveCustomer(tenantId, null, jwt)).thenReturn(existingCustomer);

        Instant slaTime = Instant.now().plusSeconds(14400);
        when(slaCalculatorService.calculateSlaDueAt(
                        eq(tenantId), eq(TicketPriority.HIGH), any(Instant.class)))
                .thenReturn(slaTime);

        when(ticketRepository.save(any(TicketEntity.class)))
                .thenAnswer(
                        invocation -> {
                            TicketEntity entity = invocation.getArgument(0);
                            entity.setId(ticketId);
                            entity.setCreatedAt(Instant.now());
                            return entity;
                        });
        when(outboxEventWriter.write(
                        eq(tenantId),
                        eq("Ticket"),
                        eq(ticketId),
                        eq(EventTypes.TICKET_CREATED),
                        any(TicketCreatedEvent.class)))
                .thenReturn(UUID.randomUUID());

        CreateTicketRequest request =
                new CreateTicketRequest("Login Issue", "Cannot sign in", TicketPriority.HIGH, null);

        TicketResponse response = ticketCommandService.createTicket(request, jwt);

        assertThat(response.id()).isEqualTo(ticketId);
        assertThat(response.tenantId()).isEqualTo(tenantId);
        assertThat(response.customerId()).isEqualTo(userId);
        assertThat(response.customerEmail()).isEqualTo("customer@example.com");
        assertThat(response.priority()).isEqualTo(TicketPriority.HIGH);
        assertThat(response.status()).isEqualTo(TicketStatus.OPEN);
        assertThat(response.slaDueAt()).isEqualTo(slaTime);

        verify(ticketRepository).save(ticketCaptor.capture());
        assertThat(ticketCaptor.getValue().getStatus()).isEqualTo(TicketStatus.OPEN);

        ArgumentCaptor<TicketCreatedEvent> eventCaptor =
                ArgumentCaptor.forClass(TicketCreatedEvent.class);
        verify(outboxEventWriter)
                .write(
                        eq(tenantId),
                        eq("Ticket"),
                        eq(ticketId),
                        eq(EventTypes.TICKET_CREATED),
                        eventCaptor.capture());
        assertThat(eventCaptor.getValue().ticketId()).isEqualTo(ticketId);
        assertThat(eventCaptor.getValue().priority()).isEqualTo(TicketPriority.HIGH);
    }

    @Test
    @DisplayName("Should default priority to NONE when null in CreateTicketRequest")
    void shouldDefaultPriorityToNoneWhenNull() {
        UserEntity customer =
                UserEntity.builder()
                        .id(userId)
                        .tenantId(tenantId)
                        .keycloakId("kc-user-456")
                        .email("newuser@example.com")
                        .firstName("New")
                        .lastName("User")
                        .role(UserRole.CUSTOMER_USER)
                        .build();
        when(userResolver.resolveCustomer(tenantId, null, jwt)).thenReturn(customer);
        when(slaCalculatorService.calculateSlaDueAt(
                        eq(tenantId), eq(TicketPriority.NONE), any(Instant.class)))
                .thenReturn(Instant.now().plusSeconds(259200));
        when(ticketRepository.save(any(TicketEntity.class)))
                .thenAnswer(
                        invocation -> {
                            TicketEntity entity = invocation.getArgument(0);
                            entity.setId(ticketId);
                            entity.setCreatedAt(Instant.now());
                            return entity;
                        });

        CreateTicketRequest request =
                new CreateTicketRequest("General inquiry", "How does pricing work?", null, null);

        TicketResponse response = ticketCommandService.createTicket(request, jwt);

        assertThat(response.priority()).isEqualTo(TicketPriority.NONE);
    }

    @Test
    @DisplayName("Should propagate ResourceNotFoundException when customerEmail not found")
    void shouldThrowWhenAgentSpecifiesNonExistentCustomer() {
        when(userResolver.resolveCustomer(tenantId, "unknown@example.com", jwt))
                .thenThrow(
                        new ResourceNotFoundException(
                                "Customer not found with email: unknown@example.com"));

        CreateTicketRequest request =
                new CreateTicketRequest(
                        "Billing bug",
                        "Incorrect charge",
                        TicketPriority.URGENT,
                        "unknown@example.com");

        assertThatThrownBy(() -> ticketCommandService.createTicket(request, jwt))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("unknown@example.com");
    }

    @Test
    @DisplayName("Should assign ticket to staff agent and write TicketAssigned outbox event")
    void shouldAssignTicketAndWriteOutboxEvent() {
        TicketEntity ticket = existingTicket(TicketStatus.OPEN);
        when(userResolver.resolveStaffActorId(jwt)).thenReturn(agentId);
        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(userResolver.requireStaffAgentId(agentId)).thenReturn(agentId);
        when(ticketRepository.save(any(TicketEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        TicketResponse response =
                ticketCommandService.assignTicket(ticketId, new AssignTicketRequest(agentId), jwt);

        assertThat(response.status()).isEqualTo(TicketStatus.ASSIGNED);
        assertThat(response.assignedTo()).isEqualTo(agentId);
        assertThat(response.assignedAt()).isNotNull();

        ArgumentCaptor<TicketAssignedEvent> eventCaptor =
                ArgumentCaptor.forClass(TicketAssignedEvent.class);
        verify(outboxEventWriter)
                .write(
                        eq(tenantId),
                        eq("Ticket"),
                        eq(ticketId),
                        eq(EventTypes.TICKET_ASSIGNED),
                        eventCaptor.capture());
        assertThat(eventCaptor.getValue().agentId()).isEqualTo(agentId);
    }

    @Test
    @DisplayName("Should update ticket status and write TicketStatusUpdated outbox event")
    void shouldUpdateTicketStatusAndWriteOutboxEvent() {
        TicketEntity ticket = existingTicket(TicketStatus.ASSIGNED);
        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(userResolver.resolveStaffActorId(jwt)).thenReturn(agentId);
        when(ticketRepository.save(any(TicketEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        TicketResponse response =
                ticketCommandService.updateTicketStatus(
                        ticketId, new UpdateTicketStatusRequest(TicketStatus.IN_PROGRESS), jwt);

        assertThat(response.status()).isEqualTo(TicketStatus.IN_PROGRESS);

        ArgumentCaptor<TicketStatusUpdatedEvent> eventCaptor =
                ArgumentCaptor.forClass(TicketStatusUpdatedEvent.class);
        verify(outboxEventWriter)
                .write(
                        eq(tenantId),
                        eq("Ticket"),
                        eq(ticketId),
                        eq(EventTypes.TICKET_STATUS_UPDATED),
                        eventCaptor.capture());
        assertThat(eventCaptor.getValue().previousStatus()).isEqualTo(TicketStatus.ASSIGNED);
        assertThat(eventCaptor.getValue().newStatus()).isEqualTo(TicketStatus.IN_PROGRESS);
        assertThat(eventCaptor.getValue().updatedBy()).isEqualTo(agentId);
    }

    @Test
    @DisplayName("Should resolve ticket and write TicketResolved outbox event")
    void shouldResolveTicketAndWriteOutboxEvent() {
        TicketEntity ticket = existingTicket(TicketStatus.IN_PROGRESS);
        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(userResolver.resolveStaffActorId(jwt)).thenReturn(agentId);
        when(ticketRepository.save(any(TicketEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        TicketResponse response =
                ticketCommandService.resolveTicket(
                        ticketId, new ResolveTicketRequest("  Reset password  "), jwt);

        assertThat(response.status()).isEqualTo(TicketStatus.RESOLVED);
        assertThat(response.resolvedBy()).isEqualTo(agentId);
        assertThat(response.resolvedAt()).isNotNull();
        assertThat(response.resolutionSummary()).isEqualTo("Reset password");

        ArgumentCaptor<TicketResolvedEvent> eventCaptor =
                ArgumentCaptor.forClass(TicketResolvedEvent.class);
        verify(outboxEventWriter)
                .write(
                        eq(tenantId),
                        eq("Ticket"),
                        eq(ticketId),
                        eq(EventTypes.TICKET_RESOLVED),
                        eventCaptor.capture());
        assertThat(eventCaptor.getValue().resolvedBy()).isEqualTo(agentId);
        assertThat(eventCaptor.getValue().resolutionSummary()).isEqualTo("Reset password");
    }

    @Test
    @DisplayName("Should throw ResourceNotFoundException when ticket does not exist")
    void shouldThrowWhenTicketNotFoundOnMutation() {
        when(userResolver.resolveStaffActorId(jwt)).thenReturn(agentId);
        when(ticketRepository.findById(ticketId)).thenReturn(Optional.empty());

        AssignTicketRequest request = new AssignTicketRequest(agentId);
        assertThatThrownBy(() -> ticketCommandService.assignTicket(ticketId, request, jwt))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(outboxEventWriter);
    }

    @Test
    @DisplayName("Should reject non-staff actor on ticket lifecycle mutations")
    void shouldRejectNonStaffActorOnMutations() {
        when(userResolver.resolveStaffActorId(jwt))
                .thenThrow(new TenantAccessDeniedException("Only staff members"));

        AssignTicketRequest request = new AssignTicketRequest(agentId);
        assertThatThrownBy(() -> ticketCommandService.assignTicket(ticketId, request, jwt))
                .isInstanceOf(TenantAccessDeniedException.class);
        verifyNoInteractions(ticketRepository, outboxEventWriter);
    }

    private TicketEntity existingTicket(TicketStatus status) {
        return TicketEntity.builder()
                .id(ticketId)
                .tenantId(tenantId)
                .customerId(userId)
                .customerEmail("customer@example.com")
                .subject("Subject")
                .description("Description")
                .priority(TicketPriority.MEDIUM)
                .status(status)
                .slaDueAt(Instant.now().plusSeconds(3600))
                .build();
    }
}
