package dev.eyad_sharkawy.triage_desk.command_service.application.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NullMarked;

@NullMarked
public record ResolveTicketRequest(
        @NotBlank(message = "Resolution summary is required")
                @Size(max = 2000, message = "Resolution summary must be at most 2000 characters")
                String resolutionSummary) {}
