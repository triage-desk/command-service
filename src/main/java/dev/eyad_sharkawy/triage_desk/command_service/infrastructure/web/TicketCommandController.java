package dev.eyad_sharkawy.triage_desk.command_service.infrastructure.web;

import dev.eyad_sharkawy.triage_desk.command_service.application.dto.AssignTicketRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.CreateTicketRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.ResolveTicketRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.TicketResponse;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.UpdateTicketStatusRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.service.TicketCommandService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/api/v1/{tenantSlug}/tickets")
@NullMarked
@RequiredArgsConstructor
public class TicketCommandController {

    private final TicketCommandService ticketCommandService;

    @PostMapping
    public ResponseEntity<TicketResponse> createTicket(
            @PathVariable String tenantSlug,
            @Valid @RequestBody CreateTicketRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        log.info(
                "Received ticket creation request for tenant '{}', customerEmail='{}',"
                        + " priority='{}'",
                tenantSlug,
                request.customerEmail(),
                request.priority());

        TicketResponse response = ticketCommandService.createTicket(request, jwt);
        URI location = URI.create("/api/v1/" + tenantSlug + "/tickets/" + response.id());

        return ResponseEntity.created(location).body(response);
    }

    @PreAuthorize("hasAnyRole('SUPPORT_AGENT', 'TENANT_ADMIN', 'TENANT_OWNER')")
    @PatchMapping("/{ticketId}/assign")
    public ResponseEntity<TicketResponse> assignTicket(
            @PathVariable String tenantSlug,
            @PathVariable UUID ticketId,
            @Valid @RequestBody AssignTicketRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        log.info(
                "Assigning ticket {} to agent {} in tenant '{}'",
                ticketId,
                request.agentId(),
                tenantSlug);
        return ResponseEntity.ok(ticketCommandService.assignTicket(ticketId, request, jwt));
    }

    @PreAuthorize("hasAnyRole('SUPPORT_AGENT', 'TENANT_ADMIN', 'TENANT_OWNER')")
    @PatchMapping("/{ticketId}/status")
    public ResponseEntity<TicketResponse> updateTicketStatus(
            @PathVariable String tenantSlug,
            @PathVariable UUID ticketId,
            @Valid @RequestBody UpdateTicketStatusRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        log.info(
                "Updating ticket {} status to {} in tenant '{}'",
                ticketId,
                request.status(),
                tenantSlug);
        return ResponseEntity.ok(ticketCommandService.updateTicketStatus(ticketId, request, jwt));
    }

    @PreAuthorize("hasAnyRole('SUPPORT_AGENT', 'TENANT_ADMIN', 'TENANT_OWNER')")
    @PatchMapping("/{ticketId}/resolve")
    public ResponseEntity<TicketResponse> resolveTicket(
            @PathVariable String tenantSlug,
            @PathVariable UUID ticketId,
            @Valid @RequestBody ResolveTicketRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        log.info("Resolving ticket {} in tenant '{}'", ticketId, tenantSlug);
        return ResponseEntity.ok(ticketCommandService.resolveTicket(ticketId, request, jwt));
    }
}
