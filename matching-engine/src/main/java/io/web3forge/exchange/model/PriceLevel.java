package io.web3forge.exchange.model;

import java.math.BigDecimal;

/**
 * Aggregated liquidity at one price level.
 */
public record PriceLevel(BigDecimal price, BigDecimal quantity, int orderCount) {
}
