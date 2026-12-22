package io.web3forge.exchange.model;

import java.math.BigDecimal;

/**
 * Incoming order request. {@code price} must be {@code null} for market orders and
 * {@code timeInForce} defaults to {@code GTC} for limit orders and {@code IOC} for market orders.
 * {@code stpMode} defaults to {@link StpMode#CANCEL_TAKER}.
 */
public record OrderRequest(
        String userId,
        String symbol,
        Side side,
        OrderType type,
        TimeInForce timeInForce,
        BigDecimal price,
        BigDecimal quantity,
        StpMode stpMode) {

    public static OrderRequest limit(String userId, String symbol, Side side, BigDecimal price, BigDecimal quantity) {
        return new OrderRequest(userId, symbol, side, OrderType.LIMIT, TimeInForce.GTC, price, quantity, null);
    }

    public static OrderRequest limit(String userId, String symbol, Side side, TimeInForce tif, BigDecimal price, BigDecimal quantity) {
        return new OrderRequest(userId, symbol, side, OrderType.LIMIT, tif, price, quantity, null);
    }

    public static OrderRequest market(String userId, String symbol, Side side, BigDecimal quantity) {
        return new OrderRequest(userId, symbol, side, OrderType.MARKET, TimeInForce.IOC, null, quantity, null);
    }

    public StpMode effectiveStpMode() {
        return stpMode == null ? StpMode.CANCEL_TAKER : stpMode;
    }

    public OrderType effectiveType() {
        return type == null ? OrderType.LIMIT : type;
    }
}
