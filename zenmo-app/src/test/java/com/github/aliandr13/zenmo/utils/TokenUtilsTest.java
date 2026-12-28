package com.github.aliandr13.zenmo.utils;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class TokenUtilsTest {

    @Test
    void tokensAreRandomAndUrlSafe() {
        String token = TokenUtils.randomToken(32);

        assertThat(token).hasSize(43).matches("[A-Za-z0-9_-]+").isNotEqualTo(TokenUtils.randomToken(32));
    }

    @Test
    void hashIsSha256InHex() {
        assertThat(TokenUtils.hash("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }
}
