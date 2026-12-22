package io.web3forge.exchange.model;

import java.math.BigDecimal;

/**
 * Static market definition.
 *
 * @param symbol        trading pair, e.g. {@code ETH-USDT}
 * @param baseAsset     asset being bought/sold, e.g. {@code ETH}
 * @param quoteAsset    pricing asset, e.g. {@code USDT}
 * @param priceScale    maximum number of decimal places allowed for prices
 * @param quantityScale maximum number of decimal places allowed for quantities
 * @param minQuantity   minimum order quantity
 * @param minNotional   minimum order value in quote asset (ignored for market orders)
 */
public record MarketConfig(
        String symbol,
        String baseAsset,
        String quoteAsset,
        int priceScale,
        int quantityScale,
        BigDecimal minQuantity,
        BigDecimal minNotional) {
}
