package com.github.aliandr13.zenmo.auth;

/**
 * Thrown on a registration while {@code zenmo.registration-enabled} is {@code false}.
 */
public class RegistrationClosedException extends RuntimeException {

    /**
     * Constructor.
     */
    public RegistrationClosedException() {
        super("Registration is closed");
    }
}
