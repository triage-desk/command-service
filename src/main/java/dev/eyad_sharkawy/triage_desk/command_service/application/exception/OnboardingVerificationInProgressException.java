package dev.eyad_sharkawy.triage_desk.command_service.application.exception;

import org.jspecify.annotations.NullMarked;

/** Thrown when concurrent verification requests target the same onboarding token. */
@NullMarked
public class OnboardingVerificationInProgressException extends RuntimeException {
    public OnboardingVerificationInProgressException(String message) {
        super(message);
    }
}
