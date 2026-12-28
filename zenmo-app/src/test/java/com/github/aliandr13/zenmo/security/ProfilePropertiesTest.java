package com.github.aliandr13.zenmo.security;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Settings that differ between dev and prod (#62), read from the real files in {@code src/main/resources}: on the test
 * classpath {@code application.properties} is hidden by the test one.
 */
class ProfilePropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withPropertyValues("spring.config.location=file:src/main/resources/")
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(CorsConfig.class);

    @Test
    void devAllowsTheLocalWebUi() {
        runner.withPropertyValues("spring.profiles.active=dev").run(context ->
                assertThat(context.getBean(CorsProperties.class).allowedOrigins()).containsExactlyInAnyOrder(
                        "http://localhost:5173",
                        "http://localhost:3000",
                        "http://127.0.0.1:5173",
                        "http://127.0.0.1:3000"));
    }

    @Test
    void prodAllowsOnlyTheSite() {
        runner.withPropertyValues("spring.profiles.active=prod").run(context ->
                assertThat(context.getBean(CorsProperties.class).allowedOrigins())
                        .containsExactly("https://zenmo.fyi"));
    }

    @Test
    void envVariableOverridesTheProdOrigins() {
        runner.withPropertyValues("spring.profiles.active=prod",
                "ZENMO_CORS_ALLOWED_ORIGINS=https://a.example.com,https://b.example.com").run(context ->
                assertThat(context.getBean(CorsProperties.class).allowedOrigins())
                        .containsExactly("https://a.example.com", "https://b.example.com"));
    }

    @Test
    void noOriginIsAllowedWhenNotSet() {
        new ApplicationContextRunner().withUserConfiguration(CorsConfig.class).run(context ->
                assertThat(context.getBean(CorsProperties.class).allowedOrigins()).isEmpty());
    }

    @Test
    void prodCreatesBeansAtStartupAndShowsNoHealthDetails() {
        runner.withPropertyValues("spring.profiles.active=prod").run(context -> {
            var env = context.getEnvironment();
            assertThat(env.getProperty("spring.main.lazy-initialization")).isEqualTo("false");
            assertThat(env.getProperty("management.endpoint.health.show-details")).isEqualTo("never");
            assertThat(env.getProperty("management.endpoint.health.probes.enabled")).isEqualTo("false");
            assertThat(env.getProperty("management.endpoints.web.exposure.include")).isEqualTo("health");
        });
    }

    @Test
    void prodEmailIsOffByDefaultAndRequiresTls() {
        runner.withPropertyValues("spring.profiles.active=prod").run(context -> {
            var env = context.getEnvironment();
            assertThat(env.getProperty("zenmo.mail.enabled")).isEqualTo("false");
            assertThat(env.getProperty("zenmo.mail.from")).isEqualTo("Zenmo <no-reply@zenmo.fyi>");
            assertThat(env.getProperty("zenmo.web-url")).isEqualTo("https://zenmo.fyi");
            assertThat(env.getProperty("spring.mail.host")).isEqualTo("smtp.resend.com");
            assertThat(env.getProperty("spring.mail.port")).isEqualTo("587");
            assertThat(env.getProperty("spring.mail.properties.mail.smtp.starttls.required")).isEqualTo("true");
            assertThat(env.getProperty("spring.mail.properties.mail.smtp.quitwait")).isEqualTo("false");
            assertThat(env.getProperty("management.health.mail.enabled")).isEqualTo("false");
        });
    }

    @Test
    void devSendsEmailToLocalMailpitWithoutLogin() {
        runner.withPropertyValues("spring.profiles.active=dev").run(context -> {
            var env = context.getEnvironment();
            assertThat(env.getProperty("zenmo.mail.enabled")).isEqualTo("true");
            assertThat(env.getProperty("spring.mail.host")).isEqualTo("localhost");
            assertThat(env.getProperty("spring.mail.username")).isEmpty();
            assertThat(env.getProperty("zenmo.web-url")).isEqualTo("http://localhost:5173");
            assertThat(env.getProperty("spring.mail.properties.mail.smtp.starttls.required")).isEqualTo("false");
            assertThat(env.getProperty("management.health.mail.enabled")).isEqualTo("false");
        });
    }

    @Configuration
    @EnableConfigurationProperties(CorsProperties.class)
    static class CorsConfig {
    }
}
