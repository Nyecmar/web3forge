package io.web3forge.exchange.service;

import io.web3forge.exchange.engine.ExchangeListener;
import io.web3forge.exchange.engine.MatchingEngine;
import io.web3forge.exchange.model.AccountSnapshot;
import io.web3forge.exchange.model.Amounts;
import io.web3forge.exchange.model.ExchangeException;
import io.web3forge.exchange.model.MarketConfig;
import io.web3forge.exchange.model.MarketSummary;
import io.web3forge.exchange.model.OrderBookSnapshot;
import io.web3forge.exchange.model.OrderRequest;
import io.web3forge.exchange.model.OrderType;
import io.web3forge.exchange.model.OrderView;
import io.web3forge.exchange.model.PlaceOrderResult;
import io.web3forge.exchange.model.Side;
import io.web3forge.exchange.model.TimeInForce;
import io.web3forge.exchange.model.Trade;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

/**
 * Exchange facade that combines the {@link MatchingEngine} with account balances, fund freezing,
 * trade settlement and fee collection.
 *
 * <p>Lifecycle of a trade:</p>
 * <ol>
 *   <li><b>Freeze</b> - on order entry the taker's funds are moved from available to frozen. Buy
 *       orders freeze quote currency at limit price plus the taker fee buffer (market buys freeze
 *       the estimated cost of walking the book); sell orders freeze base currency.</li>
 *   <li><b>Match</b> - the engine matches the order and produces trades at maker prices.</li>
 *   <li><b>Settle</b> - each trade debits the buyer's frozen quote (notional + buyer fee), credits
 *       the buyer's base, debits the seller's frozen base and credits quote minus the seller fee.
 *       Fees are credited to the reserved {@value #FEE_ACCOUNT} account.</li>
 *   <li><b>Release</b> - any frozen remainder of orders that are no longer open (filled, expired,
 *       rejected or cancelled) is returned to available.</li>
 * </ol>
 *
 * <p>A single lock serialises all operations so matching and settlement are atomic. That is
 * sufficient for a single-node demo exchange; a production deployment would shard by symbol and
 * persist a journal.</p>
 */
public final class ExchangeService {

    /** Reserved account that collects trading fees. */
    public static final String FEE_ACCOUNT = "EXCHANGE_FEES";
    public static final int MAX_RECENT_TRADES = 5000;
    public static final int MAX_TRADES_PAGE = 500;
    /**
     * Extra quote amount frozen on BUY orders to absorb per-fill fee rounding. Any unused buffer is
     * released when the order closes.
     */
    public static final BigDecimal FREEZE_BUFFER = new BigDecimal("0.0001");
    private static final Pattern ASSET_PATTERN = Pattern.compile("^[A-Z0-9]{1,20}$");

    private final MatchingEngine engine;
    private final Map<String, MarketConfig> markets;
    private final BigDecimal makerFeeRate;
    private final BigDecimal takerFeeRate;
    private final ReentrantLock lock = new ReentrantLock();

    /** Guarded by {@link #lock}. */
    private final Map<String, Account> accounts = new HashMap<>();
    /** Remaining frozen quote per BUY order, keyed by order id. Guarded by {@link #lock}. */
    private final Map<Long, BigDecimal> frozenQuoteByOrder = new HashMap<>();
    /** Newest-first trade tape per symbol. Guarded by {@link #lock}. */
    private final Map<String, Deque<Trade>> recentTrades = new HashMap<>();

    public ExchangeService(MatchingEngine engine, Collection<MarketConfig> markets, BigDecimal makerFeeRate, BigDecimal takerFeeRate) {
        if (engine == null) {
            throw new IllegalArgumentException("engine is required");
        }
        if (markets == null || markets.isEmpty()) {
            throw new IllegalArgumentException("At least one market is required");
        }
        this.engine = engine;
        this.makerFeeRate = validateRate(makerFeeRate, "makerFeeRate");
        this.takerFeeRate = validateRate(takerFeeRate, "takerFeeRate");
        Map<String, MarketConfig> map = new LinkedHashMap<>();
        for (MarketConfig raw : markets) {
            MarketConfig market = normalizeMarket(raw);
            if (map.put(market.symbol(), market) != null) {
                throw new IllegalArgumentException("Duplicate market: " + market.symbol());
            }
            if (!engine.symbols().contains(market.symbol())) {
                throw new IllegalArgumentException("Matching engine has no order book for symbol " + market.symbol());
            }
        }
        this.markets = Collections.unmodifiableMap(map);
    }

    public BigDecimal makerFeeRate() {
        return makerFeeRate;
    }

    public BigDecimal takerFeeRate() {
        return takerFeeRate;
    }

    public Set<String> symbols() {
        return markets.keySet();
    }

    public MarketConfig market(String symbol) {
        return markets.get(MatchingEngine.normalizeSymbol(symbol));
    }

    // ------------------------------------------------------------------ trading

    /**
     * Places an order: validates market rules, freezes funds, matches and settles.
     *
     * @throws ExchangeException with {@code INVALID_ORDER}, {@code UNKNOWN_SYMBOL} or
     *                           {@code INSUFFICIENT_BALANCE}
     */
    public PlaceOrderResult placeOrder(OrderRequest request) {
        lock.lock();
        try {
            if (request == null) {
                throw invalid("Order request is required");
            }
            String userId = requireUserId(request.userId());
            if (FEE_ACCOUNT.equals(userId)) {
                throw invalid("userId '" + FEE_ACCOUNT + "' is reserved");
            }
            String symbol = MatchingEngine.normalizeSymbol(request.symbol());
            MarketConfig market = markets.get(symbol);
            if (market == null) {
                throw new ExchangeException(ExchangeException.UNKNOWN_SYMBOL, "Unknown symbol: " + symbol);
            }
            if (request.side() == null) {
                throw invalid("side is required (BUY or SELL)");
            }
            OrderType type = request.effectiveType();
            BigDecimal quantity = Amounts.positive(request.quantity(), "quantity", Amounts.SCALE);
            BigDecimal price = null;
            if (type == OrderType.LIMIT) {
                price = Amounts.positive(request.price(), "price", Amounts.SCALE);
            } else {
                if (request.price() != null) {
                    throw invalid("Market orders must not specify a price");
                }
                if (request.timeInForce() != null && request.timeInForce() != TimeInForce.IOC) {
                    throw invalid("Market orders only support IOC time-in-force");
                }
            }
            checkMarketRules(market, type, price, quantity);

            OrderRequest normalized = new OrderRequest(
                    userId, symbol, request.side(), type, request.timeInForce(), price, quantity, request.stpMode());

            Account account = account(userId);
            String base = market.baseAsset();
            String quote = market.quoteAsset();
            Side side = request.side();

            // 1. Freeze funds.
            BigDecimal takerFrozenQuote = BigDecimal.ZERO;
            if (side == Side.BUY) {
                BigDecimal quoteNeed;
                if (type == OrderType.LIMIT) {
                    quoteNeed = Amounts.quote(price, quantity);
                } else {
                    quoteNeed = engine.estimateMarketBuyCost(symbol, quantity, userId, normalized.effectiveStpMode());
                }
                if (quoteNeed.signum() > 0) {
                    // A small buffer absorbs rounding differences between estimated and actual fills.
                    takerFrozenQuote = Amounts.ceil8(quoteNeed.multiply(BigDecimal.ONE.add(takerFeeRate))).add(FREEZE_BUFFER);
                    account.freeze(quote, takerFrozenQuote);
                }
            } else {
                account.freeze(base, quantity);
            }

            // 2. Match.
            PlaceOrderResult result;
            try {
                result = engine.placeOrder(normalized);
            } catch (RuntimeException e) {
                rollbackFreeze(account, side, base, quote, quantity, takerFrozenQuote);
                throw e;
            }

            OrderView taker = result.order();
            if (side == Side.BUY && takerFrozenQuote.signum() > 0) {
                frozenQuoteByOrder.put(taker.id(), takerFrozenQuote);
            }

            // 3. Settle trades and release leftovers of closed orders.
            Set<Long> touched = new LinkedHashSet<>();
            touched.add(taker.id());
            try {
                for (Trade trade : result.trades()) {
                    touched.add(trade.buyOrderId());
                    touched.add(trade.sellOrderId());
                    settleTrade(trade, market);
                }
                for (Long orderId : touched) {
                    OrderView view = engine.getOrder(orderId).orElse(null);
                    if (view != null) {
                        releaseIfClosed(view, market);
                    }
                }
            } catch (RuntimeException e) {
                // Settlement failures indicate an engine/accounting bug; surface them loudly.
                throw new IllegalStateException("Settlement failed for order " + taker.id() + ": " + e.getMessage(), e);
            }

            // 4. Record trades on the session tape.
            Deque<Trade> tape = recentTrades.computeIfAbsent(symbol, key -> new ArrayDeque<>());
            for (Trade trade : result.trades()) {
                tape.addFirst(trade);
            }
            while (tape.size() > MAX_RECENT_TRADES) {
                tape.removeLast();
            }
            return result;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Cancels an open order owned by {@code userId} and releases its remaining frozen funds.
     */
    public OrderView cancelOrder(String userId, long orderId) {
        lock.lock();
        try {
            String uid = requireUserId(userId);
            OrderView existing = engine.getOrder(orderId)
                    .orElseThrow(() -> new ExchangeException(ExchangeException.ORDER_NOT_FOUND, "Order not found: " + orderId));
            if (!existing.userId().equals(uid)) {
                throw new ExchangeException(ExchangeException.ORDER_NOT_OWNED, "Order " + orderId + " does not belong to user " + uid);
            }
            if (!existing.isOpen()) {
                throw new ExchangeException(ExchangeException.ORDER_NOT_OPEN, "Order " + orderId + " is not open (status " + existing.status() + ")");
            }
            OrderView canceled = engine.cancelOrder(existing.symbol(), orderId)
                    .orElseThrow(() -> new ExchangeException(ExchangeException.ORDER_NOT_OPEN, "Order " + orderId + " is not open"));
            releaseIfClosed(canceled, markets.get(existing.symbol()));
            return canceled;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Cancels an open limit order and replaces it with a new order at the given price and quantity.
     * The replacement loses time priority. If the replacement fails validation or balance checks,
     * the original order stays cancelled.
     */
    public PlaceOrderResult modifyOrder(String userId, long orderId, BigDecimal newPrice, BigDecimal newQuantity) {
        lock.lock();
        try {
            String uid = requireUserId(userId);
            OrderView existing = engine.getOrder(orderId)
                    .orElseThrow(() -> new ExchangeException(ExchangeException.ORDER_NOT_FOUND, "Order not found: " + orderId));
            if (!existing.userId().equals(uid)) {
                throw new ExchangeException(ExchangeException.ORDER_NOT_OWNED, "Order " + orderId + " does not belong to user " + uid);
            }
            if (!existing.isOpen()) {
                throw new ExchangeException(ExchangeException.ORDER_NOT_OPEN, "Order " + orderId + " is not open (status " + existing.status() + ")");
            }
            if (existing.type() != OrderType.LIMIT) {
                throw new ExchangeException(ExchangeException.INVALID_MODIFY, "Only resting limit orders can be modified");
            }
            cancelOrder(uid, orderId);
            OrderRequest replacement = new OrderRequest(
                    uid, existing.symbol(), existing.side(), OrderType.LIMIT, existing.timeInForce(),
                    newPrice, newQuantity, existing.stpMode());
            return placeOrder(replacement);
        } finally {
            lock.unlock();
        }
    }

    // ------------------------------------------------------------------ queries

    public OrderBookSnapshot getOrderBook(String symbol, int depth) {
        requireMarket(symbol);
        return engine.getOrderBook(symbol, depth);
    }

    /**
     * Returns up to {@code limit} most recent trades for a symbol, newest first.
     */
    public List<Trade> getTrades(String symbol, int limit) {
        if (limit < 1 || limit > MAX_TRADES_PAGE) {
            throw invalid("limit must be between 1 and " + MAX_TRADES_PAGE);
        }
        String normalized = requireMarket(symbol);
        lock.lock();
        try {
            Deque<Trade> tape = recentTrades.get(normalized);
            if (tape == null || tape.isEmpty()) {
                return List.of();
            }
            List<Trade> page = new ArrayList<>(Math.min(limit, tape.size()));
            for (Trade trade : tape) {
                if (page.size() >= limit) {
                    break;
                }
                page.add(trade);
            }
            return List.copyOf(page);
        } finally {
            lock.unlock();
        }
    }

    public List<OrderView> getOpenOrders(String userId, String symbol) {
        String uid = requireUserId(userId);
        lock.lock();
        try {
            List<OrderView> result = new ArrayList<>();
            if (symbol != null && !symbol.isBlank()) {
                String normalized = requireMarket(symbol);
                for (OrderView view : engine.getOpenOrders(normalized)) {
                    if (view.userId().equals(uid)) {
                        result.add(view);
                    }
                }
            } else {
                for (String s : markets.keySet()) {
                    for (OrderView view : engine.getOpenOrders(s)) {
                        if (view.userId().equals(uid)) {
                            result.add(view);
                        }
                    }
                }
            }
            result.sort((a, b) -> Long.compare(b.sequence(), a.sequence()));
            return result;
        } finally {
            lock.unlock();
        }
    }

    public OrderView getOrder(long orderId) {
        return engine.getOrder(orderId)
                .orElseThrow(() -> new ExchangeException(ExchangeException.ORDER_NOT_FOUND, "Order not found: " + orderId));
    }

    public AccountSnapshot getAccount(String userId) {
        String uid = requireUserId(userId);
        lock.lock();
        try {
            return snapshot(account(uid));
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns market definitions enriched with session statistics computed from retained trades.
     */
    public List<MarketSummary> getMarkets() {
        lock.lock();
        try {
            List<MarketSummary> summaries = new ArrayList<>(markets.size());
            for (MarketConfig market : markets.values()) {
                Deque<Trade> tape = recentTrades.getOrDefault(market.symbol(), new ArrayDeque<>());
                BigDecimal high = null;
                BigDecimal low = null;
                BigDecimal baseVolume = BigDecimal.ZERO;
                BigDecimal quoteVolume = BigDecimal.ZERO;
                BigDecimal lastPrice = null;
                long lastTradeTime = 0L;
                for (Trade trade : tape) {
                    if (high == null || trade.price().compareTo(high) > 0) {
                        high = trade.price();
                    }
                    if (low == null || trade.price().compareTo(low) < 0) {
                        low = trade.price();
                    }
                    baseVolume = baseVolume.add(trade.quantity());
                    quoteVolume = quoteVolume.add(trade.quoteQuantity());
                    if (lastPrice == null) {
                        lastPrice = trade.price();
                        lastTradeTime = trade.timestamp();
                    }
                }
                if (lastPrice == null) {
                    lastPrice = engine.getOrderBook(market.symbol(), 1).lastPrice();
                }
                summaries.add(new MarketSummary(
                        market.symbol(), market.baseAsset(), market.quoteAsset(), market.priceScale(), market.quantityScale(),
                        market.minQuantity(), market.minNotional(), lastPrice, high, low,
                        Amounts.round8(baseVolume), Amounts.round8(quoteVolume), tape.size(), lastTradeTime));
            }
            return List.copyOf(summaries);
        } finally {
            lock.unlock();
        }
    }

    // ------------------------------------------------------------------ balances

    /**
     * Demo faucet: credits an account with funds out of thin air.
     */
    public AccountSnapshot deposit(String userId, String asset, BigDecimal amount) {
        String uid = requireUserId(userId);
        if (FEE_ACCOUNT.equals(uid)) {
            throw invalid("userId '" + FEE_ACCOUNT + "' is reserved");
        }
        String assetName = normalizeAsset(asset);
        BigDecimal value = Amounts.positive(amount, "amount", Amounts.SCALE);
        lock.lock();
        try {
            Account account = account(uid);
            account.creditAvailable(assetName, value);
            return snapshot(account);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Withdraws available (unfrozen) funds from an account.
     */
    public AccountSnapshot withdraw(String userId, String asset, BigDecimal amount) {
        String uid = requireUserId(userId);
        String assetName = normalizeAsset(asset);
        BigDecimal value = Amounts.positive(amount, "amount", Amounts.SCALE);
        lock.lock();
        try {
            Account account = account(uid);
            account.debitAvailable(assetName, value);
            return snapshot(account);
        } finally {
            lock.unlock();
        }
    }

    // ------------------------------------------------------------------ events

    public void addListener(ExchangeListener listener) {
        engine.addListener(listener);
    }

    public void removeListener(ExchangeListener listener) {
        engine.removeListener(listener);
    }

    // ------------------------------------------------------------------ internals

    private void settleTrade(Trade trade, MarketConfig market) {
        String base = market.baseAsset();
        String quote = market.quoteAsset();
        BigDecimal quoteValue = trade.quoteQuantity();
        boolean buyerIsTaker = trade.takerSide() == Side.BUY;
        BigDecimal buyerFeeRate = buyerIsTaker ? takerFeeRate : makerFeeRate;
        BigDecimal sellerFeeRate = buyerIsTaker ? makerFeeRate : takerFeeRate;
        BigDecimal buyerFee = Amounts.round8(quoteValue.multiply(buyerFeeRate));
        BigDecimal sellerFee = Amounts.round8(quoteValue.multiply(sellerFeeRate));

        Account buyer = account(trade.buyUserId());
        Account seller = account(trade.sellUserId());

        // Buyer: pay quote (notional + fee) from frozen, receive base.
        BigDecimal buyerDebit = quoteValue.add(buyerFee);
        buyer.debitFrozen(quote, buyerDebit);
        buyer.creditAvailable(base, trade.quantity());

        BigDecimal frozen = frozenQuoteByOrder.get(trade.buyOrderId());
        if (frozen == null) {
            throw new IllegalStateException("No frozen quote tracked for buy order " + trade.buyOrderId());
        }
        BigDecimal remainingFrozen = frozen.subtract(buyerDebit);
        if (remainingFrozen.signum() < 0) {
            throw new IllegalStateException("Frozen quote underflow for buy order " + trade.buyOrderId()
                    + ": frozen " + frozen.toPlainString() + ", debit " + buyerDebit.toPlainString());
        }
        if (remainingFrozen.signum() == 0) {
            frozenQuoteByOrder.remove(trade.buyOrderId());
        } else {
            frozenQuoteByOrder.put(trade.buyOrderId(), remainingFrozen);
        }

        // Seller: pay base from frozen, receive quote minus fee.
        seller.debitFrozen(base, trade.quantity());
        seller.creditAvailable(quote, quoteValue.subtract(sellerFee));

        // Fees are collected in quote currency.
        BigDecimal totalFee = buyerFee.add(sellerFee);
        if (totalFee.signum() > 0) {
            account(FEE_ACCOUNT).creditAvailable(quote, totalFee);
        }
    }

    /**
     * Releases any frozen funds left on an order that is no longer open.
     */
    private void releaseIfClosed(OrderView order, MarketConfig market) {
        if (order.isOpen() || market == null) {
            return;
        }
        Account account = account(order.userId());
        if (order.side() == Side.BUY) {
            BigDecimal remaining = frozenQuoteByOrder.remove(order.id());
            if (remaining != null && remaining.signum() > 0) {
                account.releaseFrozen(market.quoteAsset(), remaining);
            }
        } else {
            BigDecimal remaining = order.remainingQuantity();
            if (remaining.signum() > 0) {
                account.releaseFrozen(market.baseAsset(), remaining);
            }
        }
    }

    private void rollbackFreeze(Account account, Side side, String base, String quote, BigDecimal quantity, BigDecimal frozenQuote) {
        if (side == Side.BUY) {
            if (frozenQuote.signum() > 0) {
                account.releaseFrozen(quote, frozenQuote);
            }
        } else {
            account.releaseFrozen(base, quantity);
        }
    }

    private void checkMarketRules(MarketConfig market, OrderType type, BigDecimal price, BigDecimal quantity) {
        if (market.minQuantity() != null && quantity.compareTo(market.minQuantity()) < 0) {
            throw invalid("quantity " + quantity.toPlainString() + " is below the market minimum " + market.minQuantity().toPlainString());
        }
        if (Amounts.scaleOf(quantity) > market.quantityScale()) {
            throw invalid("quantity supports at most " + market.quantityScale() + " decimal places for " + market.symbol());
        }
        if (price != null) {
            if (Amounts.scaleOf(price) > market.priceScale()) {
                throw invalid("price supports at most " + market.priceScale() + " decimal places for " + market.symbol());
            }
            if (market.minNotional() != null) {
                BigDecimal notional = Amounts.quote(price, quantity);
                if (notional.compareTo(market.minNotional()) < 0) {
                    throw invalid("order value " + notional.toPlainString() + " is below the market minimum notional " + market.minNotional().toPlainString());
                }
            }
        }
    }

    private Account account(String userId) {
        return accounts.computeIfAbsent(userId, Account::new);
    }

    private AccountSnapshot snapshot(Account account) {
        Map<String, BigDecimal> available = new TreeMap<>();
        Map<String, BigDecimal> frozen = new TreeMap<>();
        Map<String, BigDecimal> total = new TreeMap<>();
        for (String asset : new TreeSet<>(account.assets())) {
            BigDecimal a = account.available(asset);
            BigDecimal f = account.frozen(asset);
            if (a.signum() != 0) {
                available.put(asset, a);
            }
            if (f.signum() != 0) {
                frozen.put(asset, f);
            }
            BigDecimal t = a.add(f);
            if (t.signum() != 0) {
                total.put(asset, t);
            }
        }
        return new AccountSnapshot(
                account.userId(),
                Collections.unmodifiableMap(available),
                Collections.unmodifiableMap(frozen),
                Collections.unmodifiableMap(total));
    }

    private static String requireUserId(String userId) {
        String uid = userId == null ? "" : userId.trim();
        if (uid.isEmpty()) {
            throw invalid("userId is required");
        }
        if (uid.length() > 64) {
            throw invalid("userId must be at most 64 characters");
        }
        return uid;
    }

    private String requireMarket(String symbol) {
        String normalized = MatchingEngine.normalizeSymbol(symbol);
        if (!markets.containsKey(normalized)) {
            throw new ExchangeException(ExchangeException.UNKNOWN_SYMBOL, "Unknown symbol: " + normalized);
        }
        return normalized;
    }

    private static String normalizeAsset(String asset) {
        if (asset == null || asset.isBlank()) {
            throw new ExchangeException(ExchangeException.INVALID_AMOUNT, "asset is required");
        }
        String normalized = asset.trim().toUpperCase(Locale.ROOT);
        if (!ASSET_PATTERN.matcher(normalized).matches()) {
            throw new ExchangeException(ExchangeException.INVALID_AMOUNT, "Invalid asset symbol: " + asset);
        }
        return normalized;
    }

    private static BigDecimal validateRate(BigDecimal rate, String field) {
        if (rate == null) {
            return BigDecimal.ZERO;
        }
        if (rate.signum() < 0 || rate.compareTo(BigDecimal.ONE) >= 0) {
            throw new IllegalArgumentException(field + " must be in [0, 1)");
        }
        if (Amounts.scaleOf(rate) > Amounts.SCALE) {
            throw new IllegalArgumentException(field + " supports at most 8 decimal places");
        }
        return rate.stripTrailingZeros();
    }

    private static MarketConfig normalizeMarket(MarketConfig raw) {
        if (raw == null) {
            throw new IllegalArgumentException("Market config is required");
        }
        String symbol = MatchingEngine.normalizeSymbol(raw.symbol());
        String base = normalizeAsset(raw.baseAsset());
        String quote = normalizeAsset(raw.quoteAsset());
        if (base.equals(quote)) {
            throw new IllegalArgumentException("Base and quote assets must differ for " + symbol);
        }
        if (raw.priceScale() < 0 || raw.priceScale() > Amounts.SCALE || raw.quantityScale() < 0 || raw.quantityScale() > Amounts.SCALE) {
            throw new IllegalArgumentException("priceScale and quantityScale must be between 0 and " + Amounts.SCALE);
        }
        BigDecimal minQuantity = raw.minQuantity() == null ? BigDecimal.ZERO : raw.minQuantity();
        BigDecimal minNotional = raw.minNotional() == null ? BigDecimal.ZERO : raw.minNotional();
        if (minQuantity.signum() < 0 || minNotional.signum() < 0) {
            throw new IllegalArgumentException("minQuantity and minNotional must not be negative");
        }
        return new MarketConfig(symbol, base, quote, raw.priceScale(), raw.quantityScale(), minQuantity, minNotional);
    }

    private static ExchangeException invalid(String message) {
        return new ExchangeException(ExchangeException.INVALID_ORDER, message);
    }
}
