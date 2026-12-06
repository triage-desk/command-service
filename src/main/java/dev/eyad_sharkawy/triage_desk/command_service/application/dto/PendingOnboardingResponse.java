package dev.eyad_sharkawy.triage_desk.command_service.application.dto;

import java.time.Instant;
import org.jspecify.annotations.NullMarked;

/** Response returned when onboarding verification has been dispatched. */
@NullMarked
public record PendingOnboardingResponse(
        String message, String tenantSlug, String ownerEmail, Instant expiresAt) {}
