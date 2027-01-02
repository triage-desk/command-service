package dev.eyad_sharkawy.triage_desk.command_service.application.service;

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
import dev.eyad_sharkawy.triage_desk.common.events.EventTypes;
import dev.eyad_sharkawy.triage_desk.common.events.TicketAssignedEvent;
import dev.eyad_sharkawy.triage_desk.common.events.TicketCreatedEvent;
import dev.eyad_sharkawy.triage_desk.common.events.TicketResolvedEvent;
import dev.eyad_sharkawy.triage_desk.common.events.TicketStatusUpdatedEvent;
import dev.eyad_sharkawy.triage_desk.common.exceptions.ResourceNotFoundException;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@NullMarked
@RequiredArgsConstructor
public class TicketCommandService {

    private static final String AGGREGATE_TYPE = "Ticket";

    private final TicketRepository ticketRepository;
    private final TenantUserResolver userResolver;
    private final SlaCalculatorService slaCalculatorService;
    private final OutboxEventWriter outboxEventWriter;

    @Transactional
    public TicketResponse createTicket(CreateTicketRequest request, Jwt jwt) {
        UUID tenantId = TenantContext.requireTenantId();
        Instant now = Instant.now();

        UserEntity customer = userResolver.resolveCustomer(tenantId, request.customerEmail(), jwt);
        TicketPriority priority =
                request.priority() != null ? request.priority() : TicketPriority.NONE;
        Instant slaDueAt = slaCalculatorService.calculateSlaDueAt(tenantId, priority, now);

        TicketEntity ticket =
                ticketRepository.save(
                        TicketEntity.builder()
                                .tenantId(tenantId)
                                .customerId(
                                        Objects.requireNonNull(
                                                customer.getId(), "Customer ID must not be null"))
                                .customerEmail(customer.getEmail())
                                .subject(request.subject())
                                .description(request.description())
                                .priority(priority)
                                .status(TicketStatus.OPEN)
                                .slaDueAt(slaDueAt)
                                .build());

        UUID ticketId = Objects.requireNonNull(ticket.getId(), "Saved ticket ID must not be null");
        UUID outboxEventId =
                outboxEventWriter.write(
                        tenantId,
                        AGGREGATE_TYPE,
                        ticketId,
                        EventTypes.TICKET_CREATED,
                        new TicketCreatedEvent(
                                ticketId,
                                ticket.getTenantId(),
                                ticket.getCustomerId(),
                                ticket.getCustomerEmail(),
                                ticket.getSubject(),
                                ticket.getPriority(),
                                ticket.getCreatedAt() != null ? ticket.getCreatedAt() : now,
                                ticket.getSlaDueAt()));

        log.info(
                "Ticket {} created with outbox event {} for tenant {}",
                ticketId,
                outboxEventId,
                tenantId);

        return TicketResponse.fromEntity(ticket);
    }

    @Transactional
    public TicketResponse assignTicket(UUID ticketId, AssignTicketRequest request, Jwt jwt) {
        UUID tenantId = TenantContext.requireTenantId();
        Instant now = Instant.now();

        userResolver.resolveStaffActorId(jwt);
        TicketEntity ticket = findTicketOrThrow(ticketId);
        UUID agentId = userResolver.requireStaffAgentId(request.agentId());

        ticket.assignTo(agentId, now);
        ticket = ticketRepository.save(ticket);

        outboxEventWriter.write(
                tenantId,
                AGGREGATE_TYPE,
                ticketId,
                EventTypes.TICKET_ASSIGNED,
                new TicketAssignedEvent(ticketId, tenantId, agentId, now));

        log.info("Ticket {} assigned to agent {} in tenant {}", ticketId, agentId, tenantId);
        return TicketResponse.fromEntity(ticket);
    }

    @Transactional
    public TicketResponse updateTicketStatus(
            UUID ticketId, UpdateTicketStatusRequest request, Jwt jwt) {
        UUID tenantId = TenantContext.requireTenantId();
        Instant now = Instant.now();

        TicketEntity ticket = findTicketOrThrow(ticketId);
        UUID actorId = userResolver.resolveStaffActorId(jwt);
        TicketStatus previousStatus = ticket.getStatus();

        ticket.transitionStatusTo(request.status());
        ticket = ticketRepository.save(ticket);

        outboxEventWriter.write(
                tenantId,
                AGGREGATE_TYPE,
                ticketId,
                EventTypes.TICKET_STATUS_UPDATED,
                new TicketStatusUpdatedEvent(
                        ticketId, tenantId, previousStatus, request.status(), actorId, now));

        log.info(
                "Ticket {} status updated {} -> {} by {} in tenant {}",
                ticketId,
                previousStatus,
                request.status(),
                actorId,
                tenantId);
        return TicketResponse.fromEntity(ticket);
    }

    @Transactional
    public TicketResponse resolveTicket(UUID ticketId, ResolveTicketRequest request, Jwt jwt) {
        UUID tenantId = TenantContext.requireTenantId();
        Instant now = Instant.now();

        TicketEntity ticket = findTicketOrThrow(ticketId);
        UUID actorId = userResolver.resolveStaffActorId(jwt);

        ticket.resolve(actorId, request.resolutionSummary(), now);
        ticket = ticketRepository.save(ticket);

        outboxEventWriter.write(
                tenantId,
                AGGREGATE_TYPE,
                ticketId,
                EventTypes.TICKET_RESOLVED,
                new TicketResolvedEvent(
                        ticketId,
                        tenantId,
                        actorId,
                        Objects.requireNonNull(
                                ticket.getResolutionSummary(),
                                "Resolution summary must not be null"),
                        now));

        log.info("Ticket {} resolved by {} in tenant {}", ticketId, actorId, tenantId);
        return TicketResponse.fromEntity(ticket);
    }

    private TicketEntity findTicketOrThrow(UUID ticketId) {
        return ticketRepository
                .findById(ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("Ticket not found: " + ticketId));
    }
}
