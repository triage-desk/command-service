package dev.eyad_sharkawy.triage_desk.command_service.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.eyad_sharkawy.triage_desk.common.domain.TicketPriority;
import dev.eyad_sharkawy.triage_desk.common.domain.TicketStatus;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TicketEntityTest {

    private TicketEntity buildTicket(TicketStatus status) {
        return TicketEntity.builder()
                .id(UUID.randomUUID())
                .tenantId(UUID.randomUUID())
                .customerId(UUID.randomUUID())
                .customerEmail("customer@acme.com")
                .subject("Help")
                .description("Details")
                .priority(TicketPriority.MEDIUM)
                .status(status)
                .slaDueAt(Instant.now().plusSeconds(3600))
                .build();
    }

    @Test
    void shouldAssignOpenTicketAndTransitionToAssigned() {
        TicketEntity ticket = buildTicket(TicketStatus.OPEN);
        UUID agentId = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-02T10:00:00Z");

        ticket.assignTo(agentId, now);

        assertThat(ticket.getAssignedTo()).isEqualTo(agentId);
        assertThat(ticket.getAssignedAt()).isEqualTo(now);
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.ASSIGNED);
    }

    @Test
    void shouldReassignInProgressTicketWithoutChangingStatus() {
        TicketEntity ticket = buildTicket(TicketStatus.IN_PROGRESS);
        UUID newAgentId = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-02T10:05:00Z");

        ticket.assignTo(newAgentId, now);

        assertThat(ticket.getAssignedTo()).isEqualTo(newAgentId);
        assertThat(ticket.getAssignedAt()).isEqualTo(now);
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.IN_PROGRESS);
    }

    @Test
    void shouldRejectAssignWhenResolvedOrClosed() {
        UUID agentId = UUID.randomUUID();
        Instant now = Instant.now();

        TicketEntity resolved = buildTicket(TicketStatus.RESOLVED);
        assertThatThrownBy(() -> resolved.assignTo(agentId, now))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RESOLVED");

        TicketEntity closed = buildTicket(TicketStatus.CLOSED);
        assertThatThrownBy(() -> closed.assignTo(agentId, now))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("CLOSED");
    }

    @Test
    void shouldAllowValidStatusTransitionsAndClearResolutionOnReopen() {
        TicketEntity open = buildTicket(TicketStatus.OPEN);
        open.transitionStatusTo(TicketStatus.CLOSED);
        assertThat(open.getStatus()).isEqualTo(TicketStatus.CLOSED);

        TicketEntity assigned = buildTicket(TicketStatus.ASSIGNED);
        assigned.transitionStatusTo(TicketStatus.IN_PROGRESS);
        assertThat(assigned.getStatus()).isEqualTo(TicketStatus.IN_PROGRESS);
        assigned.transitionStatusTo(TicketStatus.CLOSED);
        assertThat(assigned.getStatus()).isEqualTo(TicketStatus.CLOSED);

        TicketEntity resolved = buildTicket(TicketStatus.RESOLVED);
        resolved.setResolvedBy(UUID.randomUUID());
        resolved.setResolvedAt(Instant.now());
        resolved.setResolutionSummary("Fixed");
        resolved.transitionStatusTo(TicketStatus.IN_PROGRESS);

        assertThat(resolved.getStatus()).isEqualTo(TicketStatus.IN_PROGRESS);
        assertThat(resolved.getResolvedBy()).isNull();
        assertThat(resolved.getResolvedAt()).isNull();
        assertThat(resolved.getResolutionSummary()).isNull();

        TicketEntity resolvedToClose = buildTicket(TicketStatus.RESOLVED);
        resolvedToClose.transitionStatusTo(TicketStatus.CLOSED);
        assertThat(resolvedToClose.getStatus()).isEqualTo(TicketStatus.CLOSED);
    }

    @Test
    void shouldRejectInvalidStatusTransitionsAndDirectResolvedTransition() {
        TicketEntity open = buildTicket(TicketStatus.OPEN);
        assertThatThrownBy(() -> open.transitionStatusTo(TicketStatus.OPEN))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already in status");
        assertThatThrownBy(() -> open.transitionStatusTo(TicketStatus.IN_PROGRESS))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cannot transition");
        assertThatThrownBy(() -> open.transitionStatusTo(TicketStatus.RESOLVED))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("resolve endpoint");

        TicketEntity closed = buildTicket(TicketStatus.CLOSED);
        assertThatThrownBy(() -> closed.transitionStatusTo(TicketStatus.OPEN))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldResolveActiveTicketAndTrimSummary() {
        TicketEntity ticket = buildTicket(TicketStatus.IN_PROGRESS);
        UUID actorId = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-02T11:00:00Z");

        ticket.resolve(actorId, "  Restarted worker node  ", now);

        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.RESOLVED);
        assertThat(ticket.getResolvedBy()).isEqualTo(actorId);
        assertThat(ticket.getResolvedAt()).isEqualTo(now);
        assertThat(ticket.getResolutionSummary()).isEqualTo("Restarted worker node");
    }

    @Test
    void shouldRejectResolveOnBlankSummaryOrInactiveTicket() {
        UUID actorId = UUID.randomUUID();
        Instant now = Instant.now();

        TicketEntity active = buildTicket(TicketStatus.ASSIGNED);
        assertThatThrownBy(() -> active.resolve(actorId, "   ", now))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("blank");

        TicketEntity resolved = buildTicket(TicketStatus.RESOLVED);
        assertThatThrownBy(() -> resolved.resolve(actorId, "Done", now))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RESOLVED");

        TicketEntity closed = buildTicket(TicketStatus.CLOSED);
        assertThatThrownBy(() -> closed.resolve(actorId, "Done", now))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("CLOSED");
    }
}
