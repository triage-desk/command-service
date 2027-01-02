package dev.eyad_sharkawy.triage_desk.command_service.application.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.jspecify.annotations.NullMarked;

@NullMarked
public record AssignTicketRequest(@NotNull(message = "Agent ID is required") UUID agentId) {}
