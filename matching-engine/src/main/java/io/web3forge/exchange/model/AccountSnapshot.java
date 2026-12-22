package io.web3forge.exchange.model;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Point-in-time balance sheet of an exchange account. Maps are keyed by asset symbol.
 */
public record AccountSnapshot(
        String userId,
        Map<String, BigDecimal> available,
        Map<String, BigDecimal> frozen,
        Map<String, BigDecimal> total) {
}
