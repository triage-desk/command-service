package dev.eyad_sharkawy.triage_desk.command_service.infrastructure.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.AssignTicketRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.CreateTicketRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.ResolveTicketRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.TicketResponse;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.UpdateTicketStatusRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.service.TicketCommandService;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.config.JacksonConfig;
import dev.eyad_sharkawy.triage_desk.common.domain.TicketPriority;
import dev.eyad_sharkawy.triage_desk.common.domain.TicketStatus;
import dev.eyad_sharkawy.triage_desk.common.exceptions.TenantAccessDeniedException;
import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class TicketCommandControllerTest {

    @Mock private TicketCommandService ticketCommandService;

    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new JacksonConfig().objectMapper();

    private final UUID ticketId = UUID.randomUUID();
    private final UUID tenantId = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();
    private final UUID agentId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        TicketCommandController controller = new TicketCommandController(ticketCommandService);
        mockMvc =
                MockMvcBuilders.standaloneSetup(controller)
                        .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                        .setControllerAdvice(new GlobalExceptionHandler())
                        .build();

        Jwt jwt =
                new Jwt(
                        "mock-token",
                        Instant.now(),
                        Instant.now().plusSeconds(3600),
                        Map.of("alg", "none"),
                        Map.of("sub", "user-123", "email", "customer@example.com"));
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(jwt, Collections.emptyList()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName(
            "POST /api/v1/{tenantSlug}/tickets returns 201 Created with Location header on valid"
                    + " request")
    void shouldCreateTicketSuccessfully() throws Exception {
        TicketResponse response =
                new TicketResponse(
                        ticketId,
                        tenantId,
                        customerId,
                        "customer@example.com",
                        "Cannot access dashboard",
                        "Dashboard gives 500 error",
                        TicketPriority.HIGH,
                        TicketStatus.OPEN,
                        null,
                        null,
                        null,
                        null,
                        null,
                        Instant.now().plusSeconds(28800),
                        Instant.now(),
                        Instant.now());

        when(ticketCommandService.createTicket(any(CreateTicketRequest.class), any()))
                .thenReturn(response);

        CreateTicketRequest request =
                new CreateTicketRequest(
                        "Cannot access dashboard",
                        "Dashboard gives 500 error",
                        TicketPriority.HIGH,
                        null);

        mockMvc.perform(
                        post("/api/v1/acme-corp/tickets")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/v1/acme-corp/tickets/" + ticketId))
                .andExpect(jsonPath("$.id").value(ticketId.toString()))
                .andExpect(jsonPath("$.tenantId").value(tenantId.toString()))
                .andExpect(jsonPath("$.subject").value("Cannot access dashboard"))
                .andExpect(jsonPath("$.priority").value("HIGH"))
                .andExpect(jsonPath("$.status").value("OPEN"));

        verify(ticketCommandService).createTicket(any(CreateTicketRequest.class), any());
    }

    @Test
    @DisplayName("POST /api/v1/{tenantSlug}/tickets returns 400 Bad Request when subject is blank")
    void shouldReturnBadRequestWhenSubjectIsBlank() throws Exception {
        String invalidPayload =
                """
                {
                    "subject": "   ",
                    "description": "Valid description",
                    "priority": "LOW"
                }
                """;

        mockMvc.perform(
                        post("/api/v1/acme-corp/tickets")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(invalidPayload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Bad Request"))
                .andExpect(jsonPath("$.detail").value("Validation failed"))
                .andExpect(jsonPath("$.errors[0].field").value("subject"));
    }

    @Test
    @DisplayName(
            "POST /api/v1/{tenantSlug}/tickets returns 400 Bad Request when customerEmail is"
                    + " invalid")
    void shouldReturnBadRequestWhenEmailFormatIsInvalid() throws Exception {
        String invalidPayload =
                """
                {
                    "subject": "Valid Subject",
                    "description": "Valid description",
                    "priority": "LOW",
                    "customerEmail": "not-an-email"
                }
                """;

        mockMvc.perform(
                        post("/api/v1/acme-corp/tickets")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(invalidPayload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Bad Request"))
                .andExpect(jsonPath("$.detail").value("Validation failed"))
                .andExpect(jsonPath("$.errors[0].field").value("customerEmail"));
    }

    @Test
    @DisplayName("PATCH /assign returns 200 OK and delegates to service")
    void shouldAssignTicketSuccessfully() throws Exception {
        Instant now = Instant.now();
        TicketResponse response =
                new TicketResponse(
                        ticketId,
                        tenantId,
                        customerId,
                        "customer@example.com",
                        "Subject",
                        "Desc",
                        TicketPriority.MEDIUM,
                        TicketStatus.ASSIGNED,
                        agentId,
                        now,
                        null,
                        null,
                        null,
                        now.plusSeconds(3600),
                        now,
                        now);
        when(ticketCommandService.assignTicket(eq(ticketId), any(AssignTicketRequest.class), any()))
                .thenReturn(response);

        mockMvc.perform(
                        patch("/api/v1/acme-corp/tickets/{ticketId}/assign", ticketId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new AssignTicketRequest(agentId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ASSIGNED"))
                .andExpect(jsonPath("$.assignedTo").value(agentId.toString()));
    }

    @Test
    @DisplayName("PATCH /assign returns 400 when agentId is null and 403 when non-staff")
    void shouldValidateAndAuthorizeAssignTicket() throws Exception {
        mockMvc.perform(
                        patch("/api/v1/acme-corp/tickets/{ticketId}/assign", ticketId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("agentId"));

        when(ticketCommandService.assignTicket(eq(ticketId), any(AssignTicketRequest.class), any()))
                .thenThrow(new TenantAccessDeniedException("Only staff members"));

        mockMvc.perform(
                        patch("/api/v1/acme-corp/tickets/{ticketId}/assign", ticketId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new AssignTicketRequest(agentId))))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("PATCH /status returns 200 OK, 400 on null status, and 409 on invalid transition")
    void shouldHandleUpdateTicketStatus() throws Exception {
        Instant now = Instant.now();
        TicketResponse response =
                new TicketResponse(
                        ticketId,
                        tenantId,
                        customerId,
                        "customer@example.com",
                        "Subject",
                        "Desc",
                        TicketPriority.MEDIUM,
                        TicketStatus.IN_PROGRESS,
                        agentId,
                        now,
                        null,
                        null,
                        null,
                        now.plusSeconds(3600),
                        now,
                        now);
        when(ticketCommandService.updateTicketStatus(
                        eq(ticketId), any(UpdateTicketStatusRequest.class), any()))
                .thenReturn(response);

        mockMvc.perform(
                        patch("/api/v1/acme-corp/tickets/{ticketId}/status", ticketId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new UpdateTicketStatusRequest(
                                                        TicketStatus.IN_PROGRESS))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"));

        mockMvc.perform(
                        patch("/api/v1/acme-corp/tickets/{ticketId}/status", ticketId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("status"));

        when(ticketCommandService.updateTicketStatus(
                        eq(ticketId), any(UpdateTicketStatusRequest.class), any()))
                .thenThrow(new IllegalStateException("Cannot transition"));

        mockMvc.perform(
                        patch("/api/v1/acme-corp/tickets/{ticketId}/status", ticketId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new UpdateTicketStatusRequest(TicketStatus.OPEN))))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("PATCH /resolve returns 200 OK and 400 when resolutionSummary is blank")
    void shouldHandleResolveTicket() throws Exception {
        Instant now = Instant.now();
        TicketResponse response =
                new TicketResponse(
                        ticketId,
                        tenantId,
                        customerId,
                        "customer@example.com",
                        "Subject",
                        "Desc",
                        TicketPriority.MEDIUM,
                        TicketStatus.RESOLVED,
                        agentId,
                        now,
                        agentId,
                        now,
                        "Fixed billing webhook",
                        now.plusSeconds(3600),
                        now,
                        now);
        when(ticketCommandService.resolveTicket(
                        eq(ticketId), any(ResolveTicketRequest.class), any()))
                .thenReturn(response);

        mockMvc.perform(
                        patch("/api/v1/acme-corp/tickets/{ticketId}/resolve", ticketId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new ResolveTicketRequest("Fixed billing webhook"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.resolutionSummary").value("Fixed billing webhook"));

        mockMvc.perform(
                        patch("/api/v1/acme-corp/tickets/{ticketId}/resolve", ticketId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"resolutionSummary\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("resolutionSummary"));
    }
}
