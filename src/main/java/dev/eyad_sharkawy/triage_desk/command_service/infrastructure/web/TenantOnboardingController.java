package dev.eyad_sharkawy.triage_desk.command_service.infrastructure.web;

import dev.eyad_sharkawy.triage_desk.command_service.application.dto.PendingOnboardingResponse;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.TenantOnboardingRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.TenantOnboardingResponse;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.VerifyOnboardingRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.service.TenantOnboardingService;
import jakarta.validation.Valid;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public onboarding endpoints implementing strict verify-before-create tenant registration. */
@RestController
@RequestMapping("/api/v1/onboarding")
@NullMarked
@RequiredArgsConstructor
public class TenantOnboardingController {

    private final TenantOnboardingService onboardingService;

    @PostMapping("/tenants")
    public ResponseEntity<PendingOnboardingResponse> initiateOnboarding(
            @Valid @RequestBody TenantOnboardingRequest request) {
        PendingOnboardingResponse response = onboardingService.initiateOnboarding(request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
    }

    @PostMapping("/verify")
    public ResponseEntity<TenantOnboardingResponse> verifyOnboarding(
            @Valid @RequestBody VerifyOnboardingRequest request) {
        TenantOnboardingResponse response = onboardingService.verifyAndProvision(request.token());
        return ResponseEntity.created(URI.create(response.workspaceUrl())).body(response);
    }
}
