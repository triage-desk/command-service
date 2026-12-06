package dev.eyad_sharkawy.triage_desk.command_service.application.exception;

import org.jspecify.annotations.NullMarked;

/** Thrown when dispatching the onboarding verification notification fails. */
@NullMarked
public class OnboardingNotificationException extends RuntimeException {
    public OnboardingNotificationException(String message, Throwable cause) {
        super(message, cause);
    }
}
