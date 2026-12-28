package com.github.aliandr13.zenmo.utils;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class StringUtilsTest {

    @Test
    void toLowerCaseIsNullSafe() {
        assertThat(StringUtils.toLowerCase(null)).isEmpty();
        assertThat(StringUtils.toLowerCase("AbC")).isEqualTo("abc");
    }

    @Test
    void trimToEmptyIsNullSafe() {
        assertThat(StringUtils.trimToEmpty(null)).isEmpty();
        assertThat(StringUtils.trimToEmpty("  a b  ")).isEqualTo("a b");
    }

    @Test
    void trimToNullMapsBlankToNull() {
        assertThat(StringUtils.trimToNull(null)).isNull();
        assertThat(StringUtils.trimToNull("   ")).isNull();
        assertThat(StringUtils.trimToNull(" a ")).isEqualTo("a");
    }

    @Test
    void trimToUpperCaseKeepsNull() {
        assertThat(StringUtils.trimToUpperCase(null)).isNull();
        assertThat(StringUtils.trimToUpperCase(" uSd ")).isEqualTo("USD");
    }

    @Test
    void normalizeTrimsAndLowercases() {
        assertThat(StringUtils.normalize(null)).isEmpty();
        assertThat(StringUtils.normalize("  User@Example.COM ")).isEqualTo("user@example.com");
    }
}
