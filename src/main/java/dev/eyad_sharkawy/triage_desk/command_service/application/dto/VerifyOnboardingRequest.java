package dev.eyad_sharkawy.triage_desk.command_service.application.dto;

import jakarta.validation.constraints.NotBlank;
import org.jspecify.annotations.NullMarked;

/** Request payload containing the verification token to finalize tenant provisioning. */
@NullMarked
public record VerifyOnboardingRequest(
        @NotBlank(message = "Verification token is required") String token) {}
