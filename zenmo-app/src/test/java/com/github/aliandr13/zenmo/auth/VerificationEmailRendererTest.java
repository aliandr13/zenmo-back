package com.github.aliandr13.zenmo.auth;

import com.github.aliandr13.zenmo.email.EmailContent;
import com.github.aliandr13.zenmo.email.EmailType;
import com.github.aliandr13.zenmo.user.AppUser;
import com.github.aliandr13.zenmo.utils.TokenUtils;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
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

class VerificationEmailRendererTest {

    private static final Instant NOW = Instant.parse("2027-01-10T12:00:00Z");

    private final EmailTokenRepository tokens = mock(EmailTokenRepository.class);

    @ParameterizedTest
    @ValueSource(strings = {"https://web.example.com", "https://web.example.com/"})
    void linksToTheWebPageWithATokenStoredOnlyAsHash(String webUrl) {
        AppUser user = new AppUser(UUID.randomUUID(), "user@example.com", "hash", NOW, null, null);
        VerificationEmailRenderer renderer =
                new VerificationEmailRenderer(tokens, Clock.fixed(NOW, ZoneOffset.UTC), webUrl);

        EmailContent content = renderer.render(user, Map.of()).orElseThrow();

        assertThat(renderer.type()).isEqualTo(EmailType.VERIFY_EMAIL);
        String prefix = "\nhttps://web.example.com/confirm-email#token=";
        assertThat(content.text()).contains(prefix);
        String token = content.text().split("#token=")[1].split("\n")[0];
        assertThat(token).hasSize(43);
        assertThat(content.html()).contains("href=\"https://web.example.com/confirm-email#token=" + token + "\"");
        ArgumentCaptor<String> hash = ArgumentCaptor.forClass(String.class);
        verify(tokens).save(eq(user.getId()), eq(EmailType.VERIFY_EMAIL), hash.capture(), eq(NOW.plus(Duration.ofHours(24))), eq(NOW));
        assertThat(hash.getValue()).isEqualTo(TokenUtils.hash(token));
        verify(tokens).deleteExpired(user.getId(), NOW);
    }

    @Test
    void confirmedUserGetsNoEmailAndNoToken() {
        AppUser user = new AppUser(UUID.randomUUID(), "user@example.com", "hash", NOW, NOW, null);
        VerificationEmailRenderer renderer =
                new VerificationEmailRenderer(tokens, Clock.fixed(NOW, ZoneOffset.UTC), "https://web.example.com");

        assertThat(renderer.render(user, Map.of())).isEmpty();
        verifyNoInteractions(tokens);
    }
}
