package dev.eyad_sharkawy.triage_desk.command_service.infrastructure.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.PendingOnboardingResponse;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.TenantOnboardingRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.TenantOnboardingResponse;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.VerifyOnboardingRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.exception.InvalidOnboardingTokenException;
import dev.eyad_sharkawy.triage_desk.command_service.application.exception.OnboardingVerificationInProgressException;
import dev.eyad_sharkawy.triage_desk.command_service.application.service.TenantOnboardingService;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.config.JacksonConfig;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class TenantOnboardingControllerTest {

    @Mock private TenantOnboardingService onboardingService;

    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new JacksonConfig().objectMapper();

    @BeforeEach
    void setUp() {
        TenantOnboardingController controller = new TenantOnboardingController(onboardingService);
        mockMvc =
                MockMvcBuilders.standaloneSetup(controller)
                        .setControllerAdvice(new GlobalExceptionHandler())
                        .build();
    }

    @Test
    void shouldInitiateOnboardingAndReturnAccepted() throws Exception {
        Instant expiresAt = Instant.parse("2026-12-02T12:30:00Z");
        when(onboardingService.initiateOnboarding(any(TenantOnboardingRequest.class)))
                .thenReturn(
                        new PendingOnboardingResponse(
                                "Verification email sent.",
                                "tenant_acme_123456",
                                "owner@acme.com",
                                expiresAt));

        TenantOnboardingRequest request =
                new TenantOnboardingRequest(
                        "Acme Corp", "owner@acme.com", "Jane", "Doe", "StrongPass123!");

        mockMvc.perform(
                        post("/api/v1/onboarding/tenants")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.tenantSlug").value("tenant_acme_123456"))
                .andExpect(jsonPath("$.ownerEmail").value("owner@acme.com"));
    }

    @Test
    void shouldRejectInvalidOnboardingRequest() throws Exception {
        TenantOnboardingRequest invalidRequest =
                new TenantOnboardingRequest("A", "not-an-email", "", "Doe", "short");

        mockMvc.perform(
                        post("/api/v1/onboarding/tenants")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(invalidRequest)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors").isArray());
    }

    @Test
    void shouldVerifyOnboardingAndReturnCreated() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        when(onboardingService.verifyAndProvision("valid-token"))
                .thenReturn(
                        new TenantOnboardingResponse(
                                tenantId,
                                "Acme Corp",
                                "tenant_acme_123456",
                                ownerId,
                                "owner@acme.com",
                                "/triage-desk/tenant_acme_123456"));

        VerifyOnboardingRequest request = new VerifyOnboardingRequest("valid-token");

        mockMvc.perform(
                        post("/api/v1/onboarding/verify")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/triage-desk/tenant_acme_123456"))
                .andExpect(jsonPath("$.tenantId").value(tenantId.toString()))
                .andExpect(jsonPath("$.workspaceUrl").value("/triage-desk/tenant_acme_123456"));
    }

    @Test
    void shouldReturnBadRequestWhenTokenInvalidOrExpired() throws Exception {
        when(onboardingService.verifyAndProvision("bad-token"))
                .thenThrow(new InvalidOnboardingTokenException("Invalid or expired token"));

        mockMvc.perform(
                        post("/api/v1/onboarding/verify")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new VerifyOnboardingRequest("bad-token"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Invalid or expired token"));
    }

    @Test
    void shouldReturnConflictWhenVerificationAlreadyInProgress() throws Exception {
        when(onboardingService.verifyAndProvision("busy-token"))
                .thenThrow(new OnboardingVerificationInProgressException("Already verifying"));

        mockMvc.perform(
                        post("/api/v1/onboarding/verify")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new VerifyOnboardingRequest("busy-token"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Already verifying"));
    }
}
