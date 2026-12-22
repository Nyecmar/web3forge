package io.web3forge.exchange.model;

import java.math.BigDecimal;

/**
 * Executed trade between a taker and a resting maker order. The execution price is always the
 * maker's price, which gives the taker price improvement on any crossing limit.
 */
public record Trade(
        long id,
        long sequence,
        String symbol,
        BigDecimal price,
        BigDecimal quantity,
        BigDecimal quoteQuantity,
        long buyOrderId,
        long sellOrderId,
        String buyUserId,
        String sellUserId,
        Side takerSide,
        long timestamp) {
}
