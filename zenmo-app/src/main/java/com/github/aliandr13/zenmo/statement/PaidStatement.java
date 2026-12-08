package com.github.aliandr13.zenmo.statement;

import java.math.BigDecimal;

/**
 * A statement and the credits paid against it: the POSTED positive amounts on its card posted after its closing date
 * and, when a newer statement exists, on or before that statement's closing date (later credits belong to the newer
 * one).
 *
 * @param paid sum of those credits; 0 when there are none
 */
public record PaidStatement(Statement statement, BigDecimal paid) {
}
