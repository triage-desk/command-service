package dev.eyad_sharkawy.triage_desk.command_service.domain.entity;

import dev.eyad_sharkawy.triage_desk.common.domain.TicketPriority;
import dev.eyad_sharkawy.triage_desk.common.domain.TicketStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcType;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.dialect.type.PostgreSQLEnumJdbcType;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@Entity
@Table(name = "tickets")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@NullMarked
public class TicketEntity {

    private static final Map<TicketStatus, Set<TicketStatus>> ALLOWED_STATUS_TRANSITIONS =
            new EnumMap<>(
                    Map.of(
                            TicketStatus.OPEN,
                            EnumSet.of(TicketStatus.CLOSED),
                            TicketStatus.ASSIGNED,
                            EnumSet.of(TicketStatus.IN_PROGRESS, TicketStatus.CLOSED),
                            TicketStatus.IN_PROGRESS,
                            EnumSet.of(TicketStatus.CLOSED),
                            TicketStatus.RESOLVED,
                            EnumSet.of(TicketStatus.IN_PROGRESS, TicketStatus.CLOSED),
                            TicketStatus.CLOSED,
                            EnumSet.noneOf(TicketStatus.class)));

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private @Nullable UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "customer_email", nullable = false)
    private String customerEmail;

    @Column(name = "subject", nullable = false)
    private String subject;

    @Column(name = "description", nullable = false)
    private String description;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @JdbcType(PostgreSQLEnumJdbcType.class)
    @Column(name = "priority", nullable = false, columnDefinition = "ticket_priority")
    private TicketPriority priority = TicketPriority.NONE;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @JdbcType(PostgreSQLEnumJdbcType.class)
    @Column(name = "status", nullable = false, columnDefinition = "ticket_status")
    private TicketStatus status = TicketStatus.OPEN;

    @Column(name = "assigned_to")
    private @Nullable UUID assignedTo;

    @Column(name = "assigned_at")
    private @Nullable Instant assignedAt;

    @Column(name = "resolved_by")
    private @Nullable UUID resolvedBy;

    @Column(name = "resolved_at")
    private @Nullable Instant resolvedAt;

    @Column(name = "resolution_summary")
    private @Nullable String resolutionSummary;

    @Column(name = "sla_due_at", nullable = false)
    private Instant slaDueAt;

    @Version
    @Column(name = "version", nullable = false)
    private @Nullable Long version;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private @Nullable Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private @Nullable Instant updatedAt;

    public void assignTo(UUID agentId, Instant now) {
        requireActive("assign");
        this.assignedTo = agentId;
        this.assignedAt = now;
        if (this.status == TicketStatus.OPEN) {
            this.status = TicketStatus.ASSIGNED;
        }
    }

    public void transitionStatusTo(TicketStatus newStatus) {
        if (newStatus == TicketStatus.RESOLVED) {
            throw new IllegalArgumentException(
                    "Use the resolve endpoint to resolve a ticket with a resolution summary");
        }
        if (this.status == newStatus) {
            throw new IllegalStateException("Ticket is already in status " + newStatus);
        }
        Set<TicketStatus> allowed = ALLOWED_STATUS_TRANSITIONS.getOrDefault(this.status, Set.of());
        if (!allowed.contains(newStatus)) {
            throw new IllegalStateException(
                    "Cannot transition ticket from " + this.status + " to " + newStatus);
        }
        if (this.status == TicketStatus.RESOLVED && newStatus == TicketStatus.IN_PROGRESS) {
            this.resolvedBy = null;
            this.resolvedAt = null;
            this.resolutionSummary = null;
        }
        this.status = newStatus;
    }

    public void resolve(UUID actorId, String resolutionSummary, Instant now) {
        requireActive("resolve");
        String trimmed = resolutionSummary.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Resolution summary must not be blank");
        }
        this.status = TicketStatus.RESOLVED;
        this.resolvedBy = actorId;
        this.resolvedAt = now;
        this.resolutionSummary = trimmed;
    }

    private void requireActive(String action) {
        if (this.status == TicketStatus.RESOLVED || this.status == TicketStatus.CLOSED) {
            throw new IllegalStateException(
                    "Cannot " + action + " a ticket in status " + this.status);
        }
    }
}
