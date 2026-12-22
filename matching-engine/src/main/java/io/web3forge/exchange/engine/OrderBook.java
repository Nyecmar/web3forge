package io.web3forge.exchange.engine;

import io.web3forge.exchange.model.Amounts;
import io.web3forge.exchange.model.OrderBookSnapshot;
import io.web3forge.exchange.model.OrderStatus;
import io.web3forge.exchange.model.OrderType;
import io.web3forge.exchange.model.OrderView;
import io.web3forge.exchange.model.PriceLevel;
import io.web3forge.exchange.model.Side;
import io.web3forge.exchange.model.StpMode;
import io.web3forge.exchange.model.TimeInForce;
import io.web3forge.exchange.model.Trade;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.LongSupplier;

/**
 * Price-time priority limit order book for a single symbol.
 *
 * <p>Not thread-safe on its own: {@link MatchingEngine} guards every call by synchronising on the
 * book instance. Bids are kept in descending price order, asks in ascending order, and orders at
 * the same price are queued in FIFO (time priority) order.</p>
 */
final class OrderBook {

    private final String symbol;
    private final TreeMap<BigDecimal, LinkedHashSet<Order>> bids = new TreeMap<>(Comparator.reverseOrder());
    private final TreeMap<BigDecimal, LinkedHashSet<Order>> asks = new TreeMap<>();
    /** All orders ever accepted for this symbol (open and closed) for history lookups. */
    private final Map<Long, Order> orders = new HashMap<>();

    private BigDecimal lastPrice;
    private BigDecimal lastQuantity;
    private long lastTradeTime;

    OrderBook(String symbol) {
        this.symbol = symbol;
    }

    String symbol() {
        return symbol;
    }

    /**
     * Matches an incoming order against the opposite side and rests or closes it according to its
     * type and time-in-force. Returns the generated trades in execution order.
     */
    List<Trade> match(Order taker, LongSupplier tradeIdSupplier, LongSupplier sequenceSupplier, long now) {
        List<Trade> trades = new ArrayList<>();

        // Post-only orders are rejected outright if they would take liquidity.
        if (taker.timeInForce() == TimeInForce.POST_ONLY) {
            Order best = bestOpposite(taker.side());
            if (best != null && crosses(taker, best.price())) {
                taker.reject("POST_ONLY_WOULD_CROSS", OrderStatus.REJECTED, now);
                orders.put(taker.id(), taker);
                return trades;
            }
        }

        // FOK is all-or-nothing: check depth before executing anything.
        if (taker.timeInForce() == TimeInForce.FOK && !hasSufficientLiquidity(taker)) {
            taker.reject("FOK_INSUFFICIENT_LIQUIDITY", OrderStatus.EXPIRED, now);
            orders.put(taker.id(), taker);
            return trades;
        }

        TreeMap<BigDecimal, LinkedHashSet<Order>> opposite = taker.side() == Side.BUY ? asks : bids;
        boolean stpTriggered = false;

        while (taker.remaining().signum() > 0 && !opposite.isEmpty()) {
            Map.Entry<BigDecimal, LinkedHashSet<Order>> level = opposite.firstEntry();
            BigDecimal makerPrice = level.getKey();
            if (!crosses(taker, makerPrice)) {
                break;
            }
            LinkedHashSet<Order> queue = level.getValue();
            Iterator<Order> iterator = queue.iterator();
            while (iterator.hasNext() && taker.remaining().signum() > 0) {
                Order maker = iterator.next();
                if (taker.stpMode() == StpMode.CANCEL_TAKER && maker.userId().equals(taker.userId())) {
                    stpTriggered = true;
                    break;
                }

                BigDecimal quantity = taker.remaining().min(maker.remaining());
                BigDecimal quoteQuantity = Amounts.quote(makerPrice, quantity);

                taker.fill(quantity, now);
                maker.fill(quantity, now);
                if (maker.remaining().signum() == 0) {
                    maker.complete(now);
                    iterator.remove();
                } else {
                    maker.markPartiallyFilled(now);
                }

                boolean takerIsBuyer = taker.side() == Side.BUY;
                Trade trade = new Trade(
                        tradeIdSupplier.getAsLong(),
                        sequenceSupplier.getAsLong(),
                        symbol,
                        makerPrice,
                        quantity,
                        quoteQuantity,
                        takerIsBuyer ? taker.id() : maker.id(),
                        takerIsBuyer ? maker.id() : taker.id(),
                        takerIsBuyer ? taker.userId() : maker.userId(),
                        takerIsBuyer ? maker.userId() : taker.userId(),
                        taker.side(),
                        now);
                trades.add(trade);

                lastPrice = makerPrice;
                lastQuantity = quantity;
                lastTradeTime = now;
            }
            if (queue.isEmpty()) {
                opposite.remove(makerPrice);
            }
            if (stpTriggered) {
                break;
            }
        }

        if (taker.remaining().signum() == 0) {
            taker.complete(now);
        } else if (stpTriggered) {
            taker.reject("SELF_TRADE_PREVENTED", OrderStatus.CANCELED, now);
        } else if (taker.type() == OrderType.LIMIT
                && (taker.timeInForce() == TimeInForce.GTC || taker.timeInForce() == TimeInForce.POST_ONLY)) {
            if (taker.filledQuantity().signum() > 0) {
                taker.markPartiallyFilled(now);
            } else {
                taker.rest(now);
            }
            addToBook(taker);
        } else {
            String reason;
            if (taker.type() == OrderType.MARKET) {
                reason = "MARKET_REMAINDER_CANCELED";
            } else {
                reason = switch (taker.timeInForce()) {
                    case IOC -> "IOC_REMAINDER_CANCELED";
                    case FOK -> "FOK_NOT_FILLED";
                    default -> "MARKET_REMAINDER_CANCELED";
                };
            }
            taker.reject(reason, OrderStatus.EXPIRED, now);
        }

        orders.put(taker.id(), taker);
        return trades;
    }

    /**
     * Cancels a resting order. Returns the cancelled order, or {@code null} if the order does not
     * exist or is not open.
     */
    Order cancel(long orderId, long now) {
        Order order = orders.get(orderId);
        if (order == null || !order.isOpen()) {
            return null;
        }
        removeFromBook(order);
        order.reject("USER_CANCELED", OrderStatus.CANCELED, now);
        return order;
    }

    OrderView view(long orderId) {
        Order order = orders.get(orderId);
        return order == null ? null : order.view();
    }

    List<OrderView> openOrders() {
        List<OrderView> result = new ArrayList<>();
        bids.values().forEach(level -> level.forEach(order -> result.add(order.view())));
        asks.values().forEach(level -> level.forEach(order -> result.add(order.view())));
        result.sort(Comparator.comparingLong(OrderView::sequence));
        return result;
    }

    OrderBookSnapshot snapshot(int depth, long sequence, long now) {
        return new OrderBookSnapshot(
                symbol,
                aggregate(bids, depth),
                aggregate(asks, depth),
                lastPrice,
                lastQuantity,
                now,
                sequence);
    }

    /**
     * Estimates how much quote currency a market buy of {@code quantity} would cost by walking the
     * ask side, mirroring the exact per-fill rounding used during matching.
     */
    BigDecimal estimateBuyCost(BigDecimal quantity, String takerUserId, StpMode stpMode) {
        BigDecimal remaining = quantity;
        BigDecimal cost = BigDecimal.ZERO;
        for (Map.Entry<BigDecimal, LinkedHashSet<Order>> entry : asks.entrySet()) {
            for (Order order : entry.getValue()) {
                if (remaining.signum() == 0) {
                    break;
                }
                if (stpMode == StpMode.CANCEL_TAKER && order.userId().equals(takerUserId)) {
                    continue;
                }
                BigDecimal take = remaining.min(order.remaining());
                cost = cost.add(Amounts.quote(entry.getKey(), take));
                remaining = remaining.subtract(take);
            }
            if (remaining.signum() == 0) {
                break;
            }
        }
        return cost;
    }

    private boolean hasSufficientLiquidity(Order taker) {
        BigDecimal needed = taker.remaining();
        BigDecimal available = BigDecimal.ZERO;
        TreeMap<BigDecimal, LinkedHashSet<Order>> opposite = taker.side() == Side.BUY ? asks : bids;
        for (Map.Entry<BigDecimal, LinkedHashSet<Order>> entry : opposite.entrySet()) {
            if (!crosses(taker, entry.getKey())) {
                break;
            }
            for (Order order : entry.getValue()) {
                if (taker.stpMode() == StpMode.CANCEL_TAKER && order.userId().equals(taker.userId())) {
                    continue;
                }
                available = available.add(order.remaining());
                if (available.compareTo(needed) >= 0) {
                    return true;
                }
            }
        }
        return available.compareTo(needed) >= 0;
    }

    private Order bestOpposite(Side takerSide) {
        TreeMap<BigDecimal, LinkedHashSet<Order>> opposite = takerSide == Side.BUY ? asks : bids;
        Map.Entry<BigDecimal, LinkedHashSet<Order>> first = opposite.firstEntry();
        return first == null ? null : first.getValue().iterator().next();
    }

    private boolean crosses(Order taker, BigDecimal makerPrice) {
        if (taker.type() == OrderType.MARKET) {
            return true;
        }
        int cmp = taker.price().compareTo(makerPrice);
        return taker.side() == Side.BUY ? cmp >= 0 : cmp <= 0;
    }

    private void addToBook(Order order) {
        TreeMap<BigDecimal, LinkedHashSet<Order>> side = order.side() == Side.BUY ? bids : asks;
        side.computeIfAbsent(order.price(), price -> new LinkedHashSet<>()).add(order);
    }

    private void removeFromBook(Order order) {
        TreeMap<BigDecimal, LinkedHashSet<Order>> side = order.side() == Side.BUY ? bids : asks;
        LinkedHashSet<Order> queue = side.get(order.price());
        if (queue != null) {
            queue.remove(order);
            if (queue.isEmpty()) {
                side.remove(order.price());
            }
        }
    }

    private static List<PriceLevel> aggregate(TreeMap<BigDecimal, LinkedHashSet<Order>> side, int depth) {
        List<PriceLevel> levels = new ArrayList<>(Math.min(depth, side.size()));
        for (Map.Entry<BigDecimal, LinkedHashSet<Order>> entry : side.entrySet()) {
            if (levels.size() >= depth) {
                break;
            }
            BigDecimal quantity = BigDecimal.ZERO;
            int count = 0;
            for (Order order : entry.getValue()) {
                quantity = quantity.add(order.remaining());
                count++;
            }
            levels.add(new PriceLevel(entry.getKey(), quantity, count));
        }
        return List.copyOf(levels);
    }
}
