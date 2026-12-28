package com.github.aliandr13.zenmo.email;

/**
 * Kinds of email. Each one has an {@link EmailRenderer}.
 */
public enum EmailType {

    /** Checks that email delivery works; queued by hand with an SQL insert (see the README). */
    TEST
}
