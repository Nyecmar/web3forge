package io.web3forge.exchange.model;

import java.math.BigDecimal;

/**
 * Market definition plus session statistics derived from retained trades.
 */
public record MarketSummary(
        String symbol,
        String baseAsset,
        String quoteAsset,
        int priceScale,
        int quantityScale,
        BigDecimal minQuantity,
        BigDecimal minNotional,
        BigDecimal lastPrice,
        BigDecimal high,
        BigDecimal low,
        BigDecimal baseVolume,
        BigDecimal quoteVolume,
        int tradeCount,
        long lastTradeTime) {
}
