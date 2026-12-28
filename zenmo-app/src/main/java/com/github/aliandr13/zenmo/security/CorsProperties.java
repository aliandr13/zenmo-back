package com.github.aliandr13.zenmo.security;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * CORS settings (#62).
 *
 * @param allowedOrigins origins whose pages may call the API with credentials; none when not set
 */
@ConfigurationProperties(prefix = "zenmo.cors")
public record CorsProperties(@DefaultValue List<String> allowedOrigins) {
}
