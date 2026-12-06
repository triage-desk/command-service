package dev.eyad_sharkawy.triage_desk.command_service.application.dto;

import java.time.Instant;
import org.jspecify.annotations.NullMarked;

/** Pending tenant onboarding state stored transiently in Redis until email verification. */
@NullMarked
public record PendingTenantOnboarding(
        String tenantName,
        String tenantSlug,
        String ownerEmail,
        String firstName,
        String lastName,
        String password,
        Instant createdAt) {}
