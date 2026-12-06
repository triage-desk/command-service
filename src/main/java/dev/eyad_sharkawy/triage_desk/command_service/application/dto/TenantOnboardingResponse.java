package dev.eyad_sharkawy.triage_desk.command_service.application.dto;

import java.util.UUID;
import org.jspecify.annotations.NullMarked;

/** Response returned once email verification succeeds and tenant provisioning completes. */
@NullMarked
public record TenantOnboardingResponse(
        UUID tenantId,
        String tenantName,
        String tenantSlug,
        UUID ownerUserId,
        String ownerEmail,
        String workspaceUrl) {}
