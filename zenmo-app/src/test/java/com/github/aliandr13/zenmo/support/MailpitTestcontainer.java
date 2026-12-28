package com.github.aliandr13.zenmo.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import tools.jackson.databind.JsonNode;

/**
 * One Mailpit (SMTP server that keeps what it gets) for all email tests in this JVM.
 */
public final class MailpitTestcontainer {

    private static final int SMTP_PORT = 1025;
    private static final int HTTP_PORT = 8025;

    private static final GenericContainer<?> MAILPIT = new GenericContainer<>("axllent/mailpit:v1.35.1")
            .withExposedPorts(SMTP_PORT, HTTP_PORT)
            .waitingFor(Wait.forHttp("/readyz").forPort(HTTP_PORT));

    static {
        MAILPIT.start(); // stopped by Testcontainers' Ryuk when the JVM exits
    }

    private MailpitTestcontainer() {
    }

    /**
     * Points {@code spring.mail.*} at it.
     */
    public static void register(DynamicPropertyRegistry registry) {
        registry.add("spring.mail.host", MAILPIT::getHost);
        registry.add("spring.mail.port", () -> MAILPIT.getMappedPort(SMTP_PORT));
    }

    /**
     * Emails to this address, newest first: {@code messages_count} and {@code messages}.
     */
    public static JsonNode received(String email) {
        return client().get().uri("/api/v1/search?query={query}", "to:" + email).retrieve().body(JsonNode.class);
    }

    /**
     * Plain text body of the newest email to this address.
     */
    public static String newestText(String email) {
        String id = received(email).get("messages").get(0).get("ID").asString();
        return client().get().uri("/api/v1/message/{id}", id).retrieve().body(JsonNode.class).get("Text").asString();
    }

    private static RestClient client() {
        return RestClient.create("http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(HTTP_PORT));
    }
}
