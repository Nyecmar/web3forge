package io.web3forge.exchange.model;

import java.math.BigDecimal;
import java.util.List;

/**
 * Top-of-book snapshot. Bids are ordered best (highest) first, asks best (lowest) first.
 */
public record OrderBookSnapshot(
        String symbol,
        List<PriceLevel> bids,
        List<PriceLevel> asks,
        BigDecimal lastPrice,
        BigDecimal lastQuantity,
        long timestamp,
        long sequence) {

    public BigDecimal bestBid() {
        return bids.isEmpty() ? null : bids.get(0).price();
    }

    public BigDecimal bestAsk() {
        return asks.isEmpty() ? null : asks.get(0).price();
    }
}
