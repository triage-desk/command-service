package dev.eyad_sharkawy.triage_desk.command_service.application.service;

import dev.eyad_sharkawy.triage_desk.common.events.TenantVerificationRequestedEvent;
import org.jspecify.annotations.NullMarked;

/** Dispatches onboarding verification notifications for pending tenant registrations. */
@NullMarked
public interface OnboardingNotificationService {

    /**
     * Publishes a verification request so the notification service emails the verification link.
     *
     * @param event the verification event payload (without sensitive credentials)
     */
    void sendVerificationEmail(TenantVerificationRequestedEvent event);
}
