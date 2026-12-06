package dev.eyad_sharkawy.triage_desk.command_service.application.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NullMarked;

/** Request payload to initiate strict verify-before-create tenant onboarding. */
@NullMarked
public record TenantOnboardingRequest(
        @NotBlank(message = "Tenant name is required")
                @Size(
                        min = 2,
                        max = 100,
                        message = "Tenant name must be between 2 and 100 characters")
                String tenantName,
        @NotBlank(message = "Owner email is required")
                @Email(message = "Invalid owner email format")
                String ownerEmail,
        @NotBlank(message = "First name is required")
                @Size(max = 100, message = "First name cannot exceed 100 characters")
                String firstName,
        @NotBlank(message = "Last name is required")
                @Size(max = 100, message = "Last name cannot exceed 100 characters")
                String lastName,
        @NotBlank(message = "Password is required")
                @Size(min = 8, message = "Password must be at least 8 characters")
                String password) {}
