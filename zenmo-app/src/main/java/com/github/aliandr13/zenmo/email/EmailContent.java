package com.github.aliandr13.zenmo.email;

/**
 * A rendered email, sent with both a plain text and an HTML body.
 *
 * @param subject subject line
 * @param text    plain text body
 * @param html    HTML body
 */
public record EmailContent(String subject, String text, String html) {
}
