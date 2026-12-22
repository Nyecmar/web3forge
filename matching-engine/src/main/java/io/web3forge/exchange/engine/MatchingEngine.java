package io.web3forge.exchange.engine;

import io.web3forge.exchange.model.Amounts;
import io.web3forge.exchange.model.ExchangeException;
import io.web3forge.exchange.model.OrderBookSnapshot;
import io.web3forge.exchange.model.OrderRequest;
import io.web3forge.exchange.model.OrderType;
import io.web3forge.exchange.model.OrderView;
import io.web3forge.exchange.model.Side;
import io.web3forge.exchange.model.StpMode;
import io.web3forge.exchange.model.TimeInForce;
import io.web3forge.exchange.model.Trade;
import io.web3forge.exchange.model.PlaceOrderResult;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * In-memory multi-symbol matching engine.
 *
 * <p>Each symbol owns an independent {@link OrderBook}; operations on one book are atomic with
 * respect to each other, while different symbols can match concurrently. Order and trade ids come
 * from monotonic sequences. Listeners are notified synchronously while the book monitor is held,
 * so they must not block.</p>
 */
public final class MatchingEngine {

    public static final int DEFAULT_SNAPSHOT_DEPTH = 20;
    public static final int MAX_SNAPSHOT_DEPTH = 200;
    public static final long FIRST_ORDER_ID = 1_000_000L;

    private static final Logger log = LoggerFactory.getLogger(MatchingEngine.class);

    private final Map<String, OrderBook> books;
    private final Map<Long, String> orderSymbols = new ConcurrentHashMap<>();
    private final AtomicLong orderIds = new AtomicLong(FIRST_ORDER_ID);
    private final AtomicLong tradeIds = new AtomicLong(0L);
    private final AtomicLong sequences = new AtomicLong(0L);
    private final List<ExchangeListener> listeners = new CopyOnWriteArrayList<>();

    public MatchingEngine(Collection<String> symbols) {
        if (symbols == null || symbols.isEmpty()) {
            throw new IllegalArgumentException("At least one symbol is required");
        }
        Map<String, OrderBook> map = new LinkedHashMap<>();
        for (String raw : symbols) {
            String symbol = normalizeSymbol(raw);
            if (map.put(symbol, new OrderBook(symbol)) != null) {
                throw new IllegalArgumentException("Duplicate symbol: " + symbol);
            }
        }
        this.books = Collections.unmodifiableMap(map);
    }

    /**
     * Returns the configured symbols in insertion order.
     */
    public Set<String> symbols() {
        return books.keySet();
    }

    /**
     * Submits an order, matches it against the book and returns the resulting trades and the final
     * state of the taker order. Business rejections (post-only crossing, FOK without liquidity,
     * self-trade prevention) are reported through {@link OrderView#status()} and
     * {@link OrderView#rejectReason()} instead of exceptions; malformed requests throw
     * {@link ExchangeException}.
     */
    public PlaceOrderResult placeOrder(OrderRequest request) {
        Validated validated = validate(request);
        OrderBook book = books.get(validated.symbol);
        synchronized (book) {
            long now = System.currentTimeMillis();
            Order order = new Order(
                    orderIds.incrementAndGet(),
                    sequences.incrementAndGet(),
                    validated.userId,
                    validated.symbol,
                    validated.side,
                    validated.type,
                    validated.timeInForce,
                    validated.stpMode,
                    validated.price,
                    validated.quantity,
                    now);
            orderSymbols.put(order.id(), validated.symbol);

            List<Trade> trades = book.match(order, tradeIds::incrementAndGet, sequences::incrementAndGet, now);
            OrderView takerView = order.view();

            Set<Long> touched = new LinkedHashSet<>();
            touched.add(order.id());
            for (Trade trade : trades) {
                touched.add(trade.buyOrderId());
                touched.add(trade.sellOrderId());
            }
            for (Long orderId : touched) {
                if (orderId != order.id()) {
                    OrderView view = book.view(orderId);
                    if (view != null) {
                        emitOrder(view);
                    }
                }
            }
            emitOrder(takerView);
            for (Trade trade : trades) {
                emitTrade(trade);
            }
            emitBook(book.snapshot(DEFAULT_SNAPSHOT_DEPTH, sequences.incrementAndGet(), now));

            return new PlaceOrderResult(takerView, List.copyOf(trades));
        }
    }

    /**
     * Cancels a resting order. Returns the cancelled order, or empty if the order is unknown or
     * already closed. Ownership checks are the responsibility of the caller.
     */
    public Optional<OrderView> cancelOrder(String symbol, long orderId) {
        OrderBook book = requireBook(symbol);
        synchronized (book) {
            long now = System.currentTimeMillis();
            Order canceled = book.cancel(orderId, now);
            if (canceled == null) {
                return Optional.empty();
            }
            OrderView view = canceled.view();
            emitOrder(view);
            emitBook(book.snapshot(DEFAULT_SNAPSHOT_DEPTH, sequences.incrementAndGet(), now));
            return Optional.of(view);
        }
    }

    public Optional<OrderView> getOrder(long orderId) {
        String symbol = orderSymbols.get(orderId);
        if (symbol == null) {
            return Optional.empty();
        }
        OrderBook book = books.get(symbol);
        synchronized (book) {
            return Optional.ofNullable(book.view(orderId));
        }
    }

    /**
     * Returns all open orders for a symbol ordered by acceptance sequence.
     */
    public List<OrderView> getOpenOrders(String symbol) {
        OrderBook book = requireBook(symbol);
        synchronized (book) {
            return book.openOrders();
        }
    }

    public OrderBookSnapshot getOrderBook(String symbol, int depth) {
        if (depth < 1 || depth > MAX_SNAPSHOT_DEPTH) {
            throw new ExchangeException(ExchangeException.INVALID_ORDER,
                    "depth must be between 1 and " + MAX_SNAPSHOT_DEPTH);
        }
        OrderBook book = requireBook(symbol);
        synchronized (book) {
            return book.snapshot(depth, sequences.get(), System.currentTimeMillis());
        }
    }

    /**
     * Estimates the quote amount needed to fill a market buy of {@code quantity} against the
     * current ask side. Returns zero when no liquidity is available.
     */
    public BigDecimal estimateMarketBuyCost(String symbol, BigDecimal quantity, String takerUserId, StpMode stpMode) {
        Amounts.positive(quantity, "quantity", Amounts.SCALE);
        OrderBook book = requireBook(symbol);
        synchronized (book) {
            return book.estimateBuyCost(quantity, takerUserId, stpMode == null ? StpMode.CANCEL_TAKER : stpMode);
        }
    }

    public void addListener(ExchangeListener listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    public void removeListener(ExchangeListener listener) {
        listeners.remove(listener);
    }

    public static String normalizeSymbol(String symbol) {
        if (symbol == null || symbol.isBlank()) {
            throw new ExchangeException(ExchangeException.INVALID_ORDER, "symbol is required");
        }
        return symbol.trim().toUpperCase(Locale.ROOT);
    }

    private OrderBook requireBook(String symbol) {
        OrderBook book = books.get(normalizeSymbol(symbol));
        if (book == null) {
            throw new ExchangeException(ExchangeException.UNKNOWN_SYMBOL, "Unknown symbol: " + symbol);
        }
        return book;
    }

    private Validated validate(OrderRequest request) {
        if (request == null) {
            throw invalid("Order request is required");
        }
        String userId = request.userId() == null ? "" : request.userId().trim();
        if (userId.isEmpty()) {
            throw invalid("userId is required");
        }
        if (userId.length() > 64) {
            throw invalid("userId must be at most 64 characters");
        }
        String symbol = normalizeSymbol(request.symbol());
        if (!books.containsKey(symbol)) {
            throw new ExchangeException(ExchangeException.UNKNOWN_SYMBOL, "Unknown symbol: " + symbol);
        }
        if (request.side() == null) {
            throw invalid("side is required (BUY or SELL)");
        }
        OrderType type = request.effectiveType();
        BigDecimal quantity = Amounts.positive(request.quantity(), "quantity", Amounts.SCALE);

        BigDecimal price;
        TimeInForce timeInForce = request.timeInForce();
        if (type == OrderType.LIMIT) {
            price = Amounts.positive(request.price(), "price", Amounts.SCALE);
            if (timeInForce == null) {
                timeInForce = TimeInForce.GTC;
            }
        } else {
            if (request.price() != null) {
                throw invalid("Market orders must not specify a price");
            }
            if (timeInForce != null && timeInForce != TimeInForce.IOC) {
                throw invalid("Market orders only support IOC time-in-force");
            }
            timeInForce = TimeInForce.IOC;
            price = null;
        }
        return new Validated(userId, symbol, request.side(), type, timeInForce, price, quantity, request.effectiveStpMode());
    }

    private static ExchangeException invalid(String message) {
        return new ExchangeException(ExchangeException.INVALID_ORDER, message);
    }

    private void emitOrder(OrderView view) {
        for (ExchangeListener listener : listeners) {
            try {
                listener.onOrderUpdate(view);
            } catch (RuntimeException e) {
                log.warn("Exchange listener failed in onOrderUpdate: {}", e.getMessage());
            }
        }
    }

    private void emitTrade(Trade trade) {
        for (ExchangeListener listener : listeners) {
            try {
                listener.onTrade(trade);
            } catch (RuntimeException e) {
                log.warn("Exchange listener failed in onTrade: {}", e.getMessage());
            }
        }
    }

    private void emitBook(OrderBookSnapshot snapshot) {
        for (ExchangeListener listener : listeners) {
            try {
                listener.onBookUpdate(snapshot);
            } catch (RuntimeException e) {
                log.warn("Exchange listener failed in onBookUpdate: {}", e.getMessage());
            }
        }
    }

    private record Validated(
            String userId,
            String symbol,
            Side side,
            OrderType type,
            TimeInForce timeInForce,
            BigDecimal price,
            BigDecimal quantity,
            StpMode stpMode) {
    }
}
