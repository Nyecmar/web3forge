package io.web3forge.exchange.model;

import java.math.BigDecimal;

/**
 * Immutable public view of an order.
 */
public record OrderView(
        long id,
        long sequence,
        String userId,
        String symbol,
        Side side,
        OrderType type,
        TimeInForce timeInForce,
        StpMode stpMode,
        BigDecimal price,
        BigDecimal quantity,
        BigDecimal filledQuantity,
        BigDecimal remainingQuantity,
        OrderStatus status,
        String rejectReason,
        long createdAt,
        long updatedAt) {

    public boolean isOpen() {
        return status != null && status.isOpen();
    }
}
