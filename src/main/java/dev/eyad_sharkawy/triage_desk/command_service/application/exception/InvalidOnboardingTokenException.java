package dev.eyad_sharkawy.triage_desk.command_service.application.exception;

import org.jspecify.annotations.NullMarked;

/** Thrown when an onboarding verification token is missing, malformed, or expired. */
@NullMarked
public class InvalidOnboardingTokenException extends RuntimeException {
    public InvalidOnboardingTokenException(String message) {
        super(message);
    }
}
