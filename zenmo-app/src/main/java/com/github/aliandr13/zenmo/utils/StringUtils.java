package com.github.aliandr13.zenmo.utils;

import java.util.Locale;
import lombok.experimental.UtilityClass;

/**
 * Utility class to work with Strings.
 */
@UtilityClass
public class StringUtils {

    /**
     * Null-safe method to convert string to lower case.
     *
     * @param source string to convert to lower case, can be null.
     * @return empty string if source is null, otherwise - the String, converted to lowercase.
     */
    public static String toLowerCase(String source) {
        return source == null ? "" : source.toLowerCase();
    }

    /**
     * Null-safe trim.
     *
     * @param source string to trim, can be null.
     * @return empty string if source is null, trimmed string otherwise.
     */
    public static String trimToEmpty(String source) {
        return source == null ? "" : source.trim();
    }

    /**
     * Null-safe trim that maps blank strings to null.
     *
     * @param source string to trim, can be null.
     * @return trimmed string, or null if source is null or blank.
     */
    public static String trimToNull(String source) {
        return source == null || source.isBlank() ? null : source.trim();
    }

    /**
     * Null-safe trim and conversion to upper case, independent of the default locale.
     *
     * @param source string to convert, can be null.
     * @return trimmed upper case string, or null if source is null.
     */
    public static String trimToUpperCase(String source) {
        return source == null ? null : source.trim().toUpperCase(Locale.ROOT);
    }

    /**
     * Null-safe method to removed leading and trailing of the source string and convert to lower case.
     *
     * @param source string to normalize, can be null.
     * @return trimmed converted to lower case string and if source is not null, empty string otherwise.
     */
    public static String normalize(String source) {
        return toLowerCase(trimToEmpty(source));
    }

}
