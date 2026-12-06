package dev.eyad_sharkawy.triage_desk.command_service.application.exception;

import org.jspecify.annotations.NullMarked;

/** Thrown when a tenant with the target slug already exists. */
@NullMarked
public class TenantAlreadyExistsException extends RuntimeException {
    public TenantAlreadyExistsException(String message) {
        super(message);
    }
}
