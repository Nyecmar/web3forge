package io.web3forge.exchange.engine;

import io.web3forge.exchange.model.OrderStatus;
import io.web3forge.exchange.model.OrderType;
import io.web3forge.exchange.model.OrderView;
import io.web3forge.exchange.model.Side;
import io.web3forge.exchange.model.StpMode;
import io.web3forge.exchange.model.TimeInForce;
import java.math.BigDecimal;

/**
 * Mutable order entity owned by a single {@link OrderBook}. Never exposed outside the engine:
 * callers receive immutable {@link OrderView} snapshots.
 */
final class Order {

    private final long id;
    private final long sequence;
    private final String userId;
    private final String symbol;
    private final Side side;
    private final OrderType type;
    private final TimeInForce timeInForce;
    private final StpMode stpMode;
    private final BigDecimal price;
    private final BigDecimal quantity;
    private final long createdAt;

    private BigDecimal filledQuantity = BigDecimal.ZERO;
    private OrderStatus status = OrderStatus.NEW;
    private String rejectReason;
    private long updatedAt;

    Order(long id, long sequence, String userId, String symbol, Side side, OrderType type, TimeInForce timeInForce,
          StpMode stpMode, BigDecimal price, BigDecimal quantity, long now) {
        this.id = id;
        this.sequence = sequence;
        this.userId = userId;
        this.symbol = symbol;
        this.side = side;
        this.type = type;
        this.timeInForce = timeInForce;
        this.stpMode = stpMode;
        this.price = price;
        this.quantity = quantity;
        this.createdAt = now;
        this.updatedAt = now;
    }

    long id() {
        return id;
    }

    long sequence() {
        return sequence;
    }

    String userId() {
        return userId;
    }

    String symbol() {
        return symbol;
    }

    Side side() {
        return side;
    }

    OrderType type() {
        return type;
    }

    TimeInForce timeInForce() {
        return timeInForce;
    }

    StpMode stpMode() {
        return stpMode;
    }

    BigDecimal price() {
        return price;
    }

    BigDecimal quantity() {
        return quantity;
    }

    BigDecimal filledQuantity() {
        return filledQuantity;
    }

    BigDecimal remaining() {
        return quantity.subtract(filledQuantity);
    }

    OrderStatus status() {
        return status;
    }

    boolean isOpen() {
        return status.isOpen();
    }

    void fill(BigDecimal quantityDelta, long now) {
        this.filledQuantity = this.filledQuantity.add(quantityDelta);
        this.updatedAt = now;
    }

    void rest(long now) {
        this.status = OrderStatus.NEW;
        this.updatedAt = now;
    }

    void markPartiallyFilled(long now) {
        this.status = OrderStatus.PARTIALLY_FILLED;
        this.updatedAt = now;
    }

    void complete(long now) {
        this.status = OrderStatus.FILLED;
        this.updatedAt = now;
    }

    void reject(String reason, OrderStatus finalStatus, long now) {
        this.status = finalStatus;
        this.rejectReason = reason;
        this.updatedAt = now;
    }

    OrderView view() {
        return new OrderView(
                id, sequence, userId, symbol, side, type, timeInForce, stpMode, price, quantity,
                filledQuantity, remaining(), status, rejectReason, createdAt, updatedAt);
    }
}
