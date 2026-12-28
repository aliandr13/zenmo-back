package com.github.aliandr13.zenmo.email;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Email settings; the SMTP server is in {@code spring.mail.*}.
 *
 * @param enabled      {@code false} = emails are neither queued nor sent
 * @param from         sender, e.g. {@code Zenmo <no-reply@zenmo.fyi>}
 * @param pollInterval pause between two looks at the queue
 */
@ConfigurationProperties(prefix = "zenmo.mail")
public record EmailProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("Zenmo <no-reply@zenmo.fyi>") String from,
        @DefaultValue("10s") Duration pollInterval
) {
}
