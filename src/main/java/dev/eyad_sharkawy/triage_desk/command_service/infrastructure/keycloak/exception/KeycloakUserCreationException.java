package dev.eyad_sharkawy.triage_desk.command_service.infrastructure.keycloak.exception;

import org.jspecify.annotations.NullMarked;

/** Thrown when provisioning a user in Keycloak fails. */
@NullMarked
public class KeycloakUserCreationException extends RuntimeException {
    public KeycloakUserCreationException(String message) {
        super(message);
    }

    public KeycloakUserCreationException(String message, Throwable cause) {
        super(message, cause);
    }
}
