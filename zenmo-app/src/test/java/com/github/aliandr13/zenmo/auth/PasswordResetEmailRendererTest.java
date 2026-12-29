package com.github.aliandr13.zenmo.auth;

import com.github.aliandr13.zenmo.email.EmailContent;
import com.github.aliandr13.zenmo.email.EmailType;
import com.github.aliandr13.zenmo.user.AppUser;
import com.github.aliandr13.zenmo.utils.TokenUtils;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class PasswordResetEmailRendererTest {

    private static final Instant NOW = Instant.parse("2027-01-10T12:00:00Z");

    private final EmailTokenRepository tokens = mock(EmailTokenRepository.class);
    private final AppUser user = new AppUser(UUID.randomUUID(), "user@example.com", "hash", NOW, null, null);

    @ParameterizedTest
    @ValueSource(strings = {"https://web.example.com", "https://web.example.com/"})
    void linksToTheWebPageWithATokenStoredOnlyAsHash(String webUrl) {
        PasswordResetEmailRenderer renderer = renderer(webUrl);

        EmailContent content = renderer.render(user, PasswordResetEmailRenderer.params(NOW)).orElseThrow();

        assertThat(renderer.type()).isEqualTo(EmailType.PASSWORD_RESET);
        assertThat(content.text()).contains("\nhttps://web.example.com/reset-password#token=");
        String token = content.text().split("#token=")[1].split("\n")[0];
        assertThat(token).hasSize(43);
        assertThat(content.html()).contains("href=\"https://web.example.com/reset-password#token=" + token + "\"");
        ArgumentCaptor<String> hash = ArgumentCaptor.forClass(String.class);
        verify(tokens).save(eq(user.getId()), eq(EmailType.PASSWORD_RESET), hash.capture(), eq(NOW.plus(Duration.ofMinutes(30))), eq(NOW));
        assertThat(hash.getValue()).isEqualTo(TokenUtils.hash(token));
        verify(tokens).deleteExpired(user.getId(), NOW);
    }

    @Test
    void requestOlderThanAnHourIsDropped() {
        PasswordResetEmailRenderer renderer = renderer("https://web.example.com");
        Instant hourAgo = NOW.minus(Duration.ofHours(1));

        assertThat(renderer.render(user, PasswordResetEmailRenderer.params(hourAgo.minusMillis(1)))).isEmpty();
        verifyNoInteractions(tokens);
        assertThat(renderer.render(user, PasswordResetEmailRenderer.params(hourAgo))).isPresent();
    }

    private PasswordResetEmailRenderer renderer(String webUrl) {
        return new PasswordResetEmailRenderer(tokens, Clock.fixed(NOW, ZoneOffset.UTC), webUrl);
    }
}
