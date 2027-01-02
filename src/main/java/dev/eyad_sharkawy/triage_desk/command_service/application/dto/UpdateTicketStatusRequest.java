package dev.eyad_sharkawy.triage_desk.command_service.application.dto;

import dev.eyad_sharkawy.triage_desk.common.domain.TicketStatus;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NullMarked;

@NullMarked
public record UpdateTicketStatusRequest(
        @NotNull(message = "Ticket status is required") TicketStatus status) {}
