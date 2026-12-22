package io.web3forge.exchange.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.web3forge.exchange.model.ExchangeException;
import io.web3forge.exchange.model.OrderBookSnapshot;
import io.web3forge.exchange.model.OrderRequest;
import io.web3forge.exchange.model.OrderStatus;
import io.web3forge.exchange.model.OrderType;
import io.web3forge.exchange.model.OrderView;
import io.web3forge.exchange.model.PlaceOrderResult;
import io.web3forge.exchange.model.PriceLevel;
import io.web3forge.exchange.model.Side;
import io.web3forge.exchange.model.StpMode;
import io.web3forge.exchange.model.TimeInForce;
import io.web3forge.exchange.model.Trade;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MatchingEngineTest {

    private static final String SYMBOL = "ETH-USDT";
    private MatchingEngine engine;

    @BeforeEach
    void setUp() {
        engine = new MatchingEngine(List.of(SYMBOL, "BTC-USDT"));
    }

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    private PlaceOrderResult limit(String user, Side side, String price, String qty) {
        return engine.placeOrder(OrderRequest.limit(user, SYMBOL, side, d(price), d(qty)));
    }

    private PlaceOrderResult limit(String user, Side side, TimeInForce tif, String price, String qty) {
        return engine.placeOrder(OrderRequest.limit(user, SYMBOL, side, tif, d(price), d(qty)));
    }

    private PlaceOrderResult market(String user, Side side, String qty) {
        return engine.placeOrder(OrderRequest.market(user, SYMBOL, side, d(qty)));
    }

    private OrderBookSnapshot book(int depth) {
        return engine.getOrderBook(SYMBOL, depth);
    }

    @Test
    void restingLimitOrdersBuildTheBook() {
        PlaceOrderResult sell1 = limit("alice", Side.SELL, "10", "100");
        limit("bob", Side.SELL, "11", "100");
        limit("carol", Side.SELL, "10", "50");
        PlaceOrderResult buy = limit("dave", Side.BUY, "9", "100");

        assertThat(sell1.order().status()).isEqualTo(OrderStatus.NEW);
        assertThat(buy.order().status()).isEqualTo(OrderStatus.NEW);
        assertThat(buy.trades()).isEmpty();

        OrderBookSnapshot snapshot = book(10);
        assertThat(snapshot.asks()).containsExactly(
                new PriceLevel(d("10"), d("150"), 2),
                new PriceLevel(d("11"), d("100"), 1));
        assertThat(snapshot.bids()).containsExactly(new PriceLevel(d("9"), d("100"), 1));
        assertThat(snapshot.bestAsk()).isEqualByComparingTo("10");
        assertThat(snapshot.bestBid()).isEqualByComparingTo("9");
        assertThat(snapshot.lastPrice()).isNull();
        assertThat(engine.getOpenOrders(SYMBOL)).hasSize(4);
    }

    @Test
    void crossingLimitExecutesAtMakerPriceWithPriceImprovement() {
        PlaceOrderResult alice = limit("alice", Side.SELL, "100", "1");
        PlaceOrderResult bob = limit("bob", Side.SELL, "101", "2");
        PlaceOrderResult carol = limit("carol", Side.BUY, "102", "2");

        assertThat(carol.order().status()).isEqualTo(OrderStatus.FILLED);
        assertThat(carol.order().filledQuantity()).isEqualByComparingTo("2");
        assertThat(carol.order().remainingQuantity()).isEqualByComparingTo("0");
        assertThat(carol.trades()).hasSize(2);

        Trade first = carol.trades().get(0);
        assertThat(first.price()).isEqualByComparingTo("100"); // maker price, not the 102 limit
        assertThat(first.quantity()).isEqualByComparingTo("1");
        assertThat(first.quoteQuantity()).isEqualByComparingTo("100");
        assertThat(first.buyOrderId()).isEqualTo(carol.order().id());
        assertThat(first.sellOrderId()).isEqualTo(alice.order().id());
        assertThat(first.buyUserId()).isEqualTo("carol");
        assertThat(first.sellUserId()).isEqualTo("alice");
        assertThat(first.takerSide()).isEqualTo(Side.BUY);

        Trade second = carol.trades().get(1);
        assertThat(second.price()).isEqualByComparingTo("101");
        assertThat(second.sellOrderId()).isEqualTo(bob.order().id());
        assertThat(second.quantity()).isEqualByComparingTo("1");

        assertThat(engine.getOrder(alice.order().id()).orElseThrow().status()).isEqualTo(OrderStatus.FILLED);
        OrderView bobView = engine.getOrder(bob.order().id()).orElseThrow();
        assertThat(bobView.status()).isEqualTo(OrderStatus.PARTIALLY_FILLED);
        assertThat(bobView.remainingQuantity()).isEqualByComparingTo("1");

        OrderBookSnapshot snapshot = book(10);
        assertThat(snapshot.asks()).containsExactly(new PriceLevel(d("101"), d("1"), 1));
        assertThat(snapshot.bids()).isEmpty();
        assertThat(snapshot.lastPrice()).isEqualByComparingTo("101");
        assertThat(snapshot.lastQuantity()).isEqualByComparingTo("1");
    }

    @Test
    void priceTimePriorityIsRespected() {
        long first = limit("alice", Side.SELL, "100", "1").order().id();
        long second = limit("bob", Side.SELL, "100", "1").order().id();
        long third = limit("carol", Side.SELL, "100", "1").order().id();
        // A better price from a later participant must still jump the queue at a different level.
        limit("dave", Side.SELL, "101", "1");

        PlaceOrderResult taker = limit("eve", Side.BUY, "100", "2");
        assertThat(taker.trades()).extracting(Trade::sellOrderId).containsExactly(first, second);
        assertThat(taker.trades()).extracting(Trade::price).containsExactly(d("100"), d("100"));

        PlaceOrderResult next = limit("eve", Side.BUY, "100", "1");
        assertThat(next.trades()).extracting(Trade::sellOrderId).containsExactly(third);
        assertThat(engine.getOrder(third).orElseThrow().status()).isEqualTo(OrderStatus.FILLED);
    }

    @Test
    void partiallyFilledTakerRestsRemainderInTheBook() {
        limit("alice", Side.SELL, "100", "5");
        PlaceOrderResult buy = limit("bob", Side.BUY, "100", "8");

        assertThat(buy.trades()).hasSize(1);
        assertThat(buy.trades().get(0).quantity()).isEqualByComparingTo("5");
        assertThat(buy.order().status()).isEqualTo(OrderStatus.PARTIALLY_FILLED);
        assertThat(buy.order().filledQuantity()).isEqualByComparingTo("5");
        assertThat(buy.order().remainingQuantity()).isEqualByComparingTo("3");

        OrderBookSnapshot afterBuy = book(10);
        assertThat(afterBuy.asks()).isEmpty();
        assertThat(afterBuy.bids()).containsExactly(new PriceLevel(d("100"), d("3"), 1));

        // The resting remainder has time priority and is filled by the next seller at its price.
        PlaceOrderResult sell = limit("carol", Side.SELL, "100", "3");
        assertThat(sell.trades()).hasSize(1);
        assertThat(sell.trades().get(0).buyOrderId()).isEqualTo(buy.order().id());
        assertThat(sell.trades().get(0).price()).isEqualByComparingTo("100");
        assertThat(engine.getOrder(buy.order().id()).orElseThrow().status()).isEqualTo(OrderStatus.FILLED);
        assertThat(book(10).bids()).isEmpty();
        assertThat(book(10).asks()).isEmpty();
    }

    @Test
    void marketOrderSweepsMultipleLevelsAndExpiresUnfilledRemainder() {
        limit("alice", Side.SELL, "100", "1");
        limit("bob", Side.SELL, "101", "2");

        PlaceOrderResult buy = market("carol", Side.BUY, "3.5");
        assertThat(buy.trades()).hasSize(2);
        assertThat(buy.trades().get(0).price()).isEqualByComparingTo("100");
        assertThat(buy.trades().get(0).quantity()).isEqualByComparingTo("1");
        assertThat(buy.trades().get(1).price()).isEqualByComparingTo("101");
        assertThat(buy.trades().get(1).quantity()).isEqualByComparingTo("2");
        assertThat(buy.trades().get(1).quoteQuantity()).isEqualByComparingTo("202");
        assertThat(buy.order().status()).isEqualTo(OrderStatus.EXPIRED);
        assertThat(buy.order().rejectReason()).isEqualTo("MARKET_REMAINDER_CANCELED");
        assertThat(buy.order().filledQuantity()).isEqualByComparingTo("3");
        assertThat(buy.order().remainingQuantity()).isEqualByComparingTo("0.5");

        // The sweep consumed both ask levels and the unfilled remainder never rests.
        assertThat(book(10).asks()).isEmpty();
        assertThat(book(10).bids()).isEmpty();
        assertThat(book(10).lastPrice()).isEqualByComparingTo("101");

        // A market sell then hits the resting bid at 102 and never rests either.
        limit("dave", Side.BUY, "102", "1");
        PlaceOrderResult sell = market("carol", Side.SELL, "0.5");
        assertThat(sell.order().status()).isEqualTo(OrderStatus.FILLED);
        assertThat(sell.trades()).hasSize(1);
        assertThat(sell.trades().get(0).price()).isEqualByComparingTo("102");
        assertThat(sell.trades().get(0).takerSide()).isEqualTo(Side.SELL);
        assertThat(book(10).bids()).containsExactly(new PriceLevel(d("102"), d("0.5"), 1));
        assertThat(book(10).asks()).isEmpty();
    }

    @Test
    void marketOrderWithoutLiquidityExpires() {
        PlaceOrderResult result = market("alice", Side.BUY, "1");
        assertThat(result.trades()).isEmpty();
        assertThat(result.order().status()).isEqualTo(OrderStatus.EXPIRED);
        assertThat(result.order().rejectReason()).isEqualTo("MARKET_REMAINDER_CANCELED");
        assertThat(result.order().filledQuantity()).isEqualByComparingTo("0");
        assertThat(result.order().remainingQuantity()).isEqualByComparingTo("1");
        assertThat(book(10).bids()).isEmpty();
        assertThat(book(10).asks()).isEmpty();
    }

    @Test
    void iocFillsWhatItCanAndExpiresTheRest() {
        limit("alice", Side.SELL, "100", "1");
        PlaceOrderResult buy = limit("bob", Side.BUY, TimeInForce.IOC, "100", "2");

        assertThat(buy.trades()).hasSize(1);
        assertThat(buy.order().status()).isEqualTo(OrderStatus.EXPIRED);
        assertThat(buy.order().rejectReason()).isEqualTo("IOC_REMAINDER_CANCELED");
        assertThat(buy.order().filledQuantity()).isEqualByComparingTo("1");
        assertThat(buy.order().remainingQuantity()).isEqualByComparingTo("1");
        assertThat(book(10).bids()).isEmpty();

        PlaceOrderResult nothing = limit("carol", Side.BUY, TimeInForce.IOC, "90", "1");
        assertThat(nothing.trades()).isEmpty();
        assertThat(nothing.order().status()).isEqualTo(OrderStatus.EXPIRED);
    }

    @Test
    void fokRequiresFullLiquidityBeforeExecutingAnything() {
        limit("alice", Side.SELL, "100", "1");
        limit("bob", Side.SELL, "102", "1");

        PlaceOrderResult tooSmall = limit("carol", Side.BUY, TimeInForce.FOK, "101", "2");
        assertThat(tooSmall.trades()).isEmpty();
        assertThat(tooSmall.order().status()).isEqualTo(OrderStatus.EXPIRED);
        assertThat(tooSmall.order().rejectReason()).isEqualTo("FOK_INSUFFICIENT_LIQUIDITY");
        assertThat(tooSmall.order().filledQuantity()).isEqualByComparingTo("0");
        // Nothing was consumed by the failed FOK.
        assertThat(book(10).asks()).hasSize(2);

        PlaceOrderResult filled = limit("carol", Side.BUY, TimeInForce.FOK, "102", "2");
        assertThat(filled.order().status()).isEqualTo(OrderStatus.FILLED);
        assertThat(filled.trades()).hasSize(2);
        assertThat(book(10).asks()).isEmpty();
    }

    @Test
    void postOnlyIsRejectedWhenCrossingAndRestsWhenPassive() {
        limit("alice", Side.SELL, "100", "1");

        PlaceOrderResult crossing = limit("bob", Side.BUY, TimeInForce.POST_ONLY, "100", "1");
        assertThat(crossing.trades()).isEmpty();
        assertThat(crossing.order().status()).isEqualTo(OrderStatus.REJECTED);
        assertThat(crossing.order().rejectReason()).isEqualTo("POST_ONLY_WOULD_CROSS");
        assertThat(book(10).asks()).hasSize(1);
        assertThat(book(10).bids()).isEmpty();

        PlaceOrderResult passive = limit("bob", Side.BUY, TimeInForce.POST_ONLY, "99", "1");
        assertThat(passive.order().status()).isEqualTo(OrderStatus.NEW);
        assertThat(book(10).bids()).containsExactly(new PriceLevel(d("99"), d("1"), 1));

        PlaceOrderResult crossingSell = limit("carol", Side.SELL, TimeInForce.POST_ONLY, "99", "1");
        assertThat(crossingSell.order().status()).isEqualTo(OrderStatus.REJECTED);
        assertThat(book(10).asks()).hasSize(1);
    }

    @Test
    void cancelRemovesRestingOrderAndKeepsHistory() {
        PlaceOrderResult sell = limit("alice", Side.SELL, "100", "5");
        PlaceOrderResult buy = limit("bob", Side.BUY, "100", "3");
        assertThat(buy.trades()).hasSize(1);

        OrderView canceled = engine.cancelOrder(SYMBOL, sell.order().id()).orElseThrow();
        assertThat(canceled.status()).isEqualTo(OrderStatus.CANCELED);
        assertThat(canceled.rejectReason()).isEqualTo("USER_CANCELED");
        assertThat(canceled.filledQuantity()).isEqualByComparingTo("3");
        assertThat(canceled.remainingQuantity()).isEqualByComparingTo("2");
        assertThat(book(10).asks()).isEmpty();

        assertThat(engine.cancelOrder(SYMBOL, sell.order().id())).isEmpty();
        assertThat(engine.cancelOrder(SYMBOL, 999_999L)).isEmpty();
        assertThat(engine.getOrder(sell.order().id()).orElseThrow().status()).isEqualTo(OrderStatus.CANCELED);
    }

    @Test
    void selfTradePreventionCancelsTheTakerByDefault() {
        PlaceOrderResult sell = limit("alice", Side.SELL, "100", "1");
        PlaceOrderResult buy = engine.placeOrder(new OrderRequest(
                "alice", SYMBOL, Side.BUY, OrderType.LIMIT, TimeInForce.GTC, d("100"), d("1"), null));

        assertThat(buy.trades()).isEmpty();
        assertThat(buy.order().status()).isEqualTo(OrderStatus.CANCELED);
        assertThat(buy.order().rejectReason()).isEqualTo("SELF_TRADE_PREVENTED");
        assertThat(engine.getOrder(sell.order().id()).orElseThrow().status()).isEqualTo(OrderStatus.NEW);
        assertThat(book(10).asks()).containsExactly(new PriceLevel(d("100"), d("1"), 1));

        // Opting out allows the self-trade.
        PlaceOrderResult allowed = engine.placeOrder(new OrderRequest(
                "alice", SYMBOL, Side.BUY, OrderType.LIMIT, TimeInForce.GTC, d("100"), d("1"), StpMode.NONE));
        assertThat(allowed.order().status()).isEqualTo(OrderStatus.FILLED);
        assertThat(allowed.trades()).hasSize(1);
        assertThat(engine.getOrder(sell.order().id()).orElseThrow().status()).isEqualTo(OrderStatus.FILLED);
    }

    @Test
    void fokLiquidityIgnoresOwnOrdersWhenStpIsEnabled() {
        limit("alice", Side.SELL, "100", "1");
        // Alice's own ask is not counted, so a 2 ETH FOK cannot be filled by her own liquidity.
        PlaceOrderResult fok = limit("alice", Side.BUY, TimeInForce.FOK, "100", "2");
        assertThat(fok.order().status()).isEqualTo(OrderStatus.EXPIRED);
        assertThat(fok.order().rejectReason()).isEqualTo("FOK_INSUFFICIENT_LIQUIDITY");
        assertThat(fok.trades()).isEmpty();

        // Another user's FOK can take both asks in full.
        limit("bob", Side.SELL, "100", "1");
        PlaceOrderResult filled = limit("carol", Side.BUY, TimeInForce.FOK, "100", "2");
        assertThat(filled.order().status()).isEqualTo(OrderStatus.FILLED);
        assertThat(filled.trades()).hasSize(2);
        assertThat(book(10).asks()).isEmpty();
    }

    @Test
    void estimatesMarketBuyCostAcrossLevelsAndRespectsStp() {
        limit("alice", Side.SELL, "100", "1");
        limit("bob", Side.SELL, "101", "2");

        assertThat(engine.estimateMarketBuyCost(SYMBOL, d("2.5"), "carol", StpMode.CANCEL_TAKER))
                .isEqualByComparingTo("251.5"); // 1*100 + 1.5*101
        assertThat(engine.estimateMarketBuyCost(SYMBOL, d("5"), "carol", StpMode.CANCEL_TAKER))
                .isEqualByComparingTo("302"); // only 3 available
        // Alice's own ask is skipped under CANCEL_TAKER, but included when STP is disabled.
        assertThat(engine.estimateMarketBuyCost(SYMBOL, d("2.5"), "alice", StpMode.CANCEL_TAKER))
                .isEqualByComparingTo("202");
        assertThat(engine.estimateMarketBuyCost(SYMBOL, d("2.5"), "alice", StpMode.NONE))
                .isEqualByComparingTo("251.5");
        assertThat(engine.estimateMarketBuyCost("BTC-USDT", d("1"), "carol", StpMode.CANCEL_TAKER))
                .isEqualByComparingTo("0"); // no asks on BTC-USDT
    }

    @Test
    void snapshotAggregatesLevelsAndHonoursDepth() {
        for (int i = 1; i <= 5; i++) {
            limit("seller" + i, Side.SELL, String.valueOf(100 + i), "1");
            limit("buyer" + i, Side.BUY, String.valueOf(100 - i), "2");
        }
        limit("seller1", Side.SELL, "101", "3"); // adds to the best ask level

        OrderBookSnapshot snapshot = book(3);
        assertThat(snapshot.asks()).containsExactly(
                new PriceLevel(d("101"), d("4"), 2),
                new PriceLevel(d("102"), d("1"), 1),
                new PriceLevel(d("103"), d("1"), 1));
        assertThat(snapshot.bids()).containsExactly(
                new PriceLevel(d("99"), d("2"), 1),
                new PriceLevel(d("98"), d("2"), 1),
                new PriceLevel(d("97"), d("2"), 1));
        assertThat(book(10).asks()).hasSize(5);
        assertThat(book(1).bids()).hasSize(1);
    }

    @Test
    void symbolsAreIsolated() {
        limit("alice", Side.SELL, "100", "1");
        engine.placeOrder(OrderRequest.limit("bob", "btc-usdt", Side.BUY, d("50000"), d("0.5")));

        assertThat(engine.getOrderBook("BTC-USDT", 10).bids()).hasSize(1);
        assertThat(engine.getOrderBook(SYMBOL, 10).bids()).isEmpty();
        assertThat(engine.getOrderBook(SYMBOL, 10).asks()).hasSize(1);
        assertThat(engine.symbols()).containsExactly(SYMBOL, "BTC-USDT");
    }

    @Test
    void listenersReceiveOrderTradeAndBookEvents() {
        List<String> events = new ArrayList<>();
        ExchangeListener listener = new ExchangeListener() {
            @Override
            public void onTrade(Trade trade) {
                events.add("trade:" + trade.quantity() + "@" + trade.price());
            }

            @Override
            public void onOrderUpdate(OrderView order) {
                events.add("order:" + order.userId() + ":" + order.status());
            }

            @Override
            public void onBookUpdate(OrderBookSnapshot snapshot) {
                events.add("book:" + snapshot.sequence() + ":" + snapshot.lastPrice());
            }
        };
        engine.addListener(listener);
        // A failing listener must never break matching.
        engine.addListener(new ExchangeListener() {
            @Override
            public void onTrade(Trade trade) {
                throw new IllegalStateException("boom");
            }
        });

        PlaceOrderResult maker = limit("alice", Side.SELL, "100", "1");
        events.clear();
        PlaceOrderResult taker = limit("bob", Side.BUY, "100", "1");

        assertThat(taker.order().status()).isEqualTo(OrderStatus.FILLED);
        assertThat(events).containsExactly(
                "order:alice:FILLED",
                "order:bob:FILLED",
                "trade:1@100",
                "book:" + events.get(3).split(":")[1] + ":100");

        events.clear();
        PlaceOrderResult resting = limit("carol", Side.BUY, "90", "1");
        events.clear();
        engine.cancelOrder(SYMBOL, resting.order().id());
        assertThat(events).hasSize(2);
        assertThat(events.get(0)).isEqualTo("order:carol:CANCELED");
        assertThat(events.get(1)).startsWith("book:");
        assertThat(maker.order().id()).isNotEqualTo(taker.order().id());
    }

    @Test
    void sequencesAndIdsAreMonotonic() {
        PlaceOrderResult a = limit("alice", Side.SELL, "100", "2");
        PlaceOrderResult b = limit("bob", Side.BUY, "100", "1");
        PlaceOrderResult c = limit("carol", Side.BUY, "100", "1");

        assertThat(b.order().id()).isGreaterThan(a.order().id());
        assertThat(c.order().id()).isGreaterThan(b.order().id());
        assertThat(b.order().sequence()).isGreaterThan(a.order().sequence());
        assertThat(b.trades().get(0).id()).isLessThan(c.trades().get(0).id());
        assertThat(c.trades().get(0).sequence()).isGreaterThan(b.trades().get(0).sequence());
    }

    @Test
    void rejectsMalformedOrders() {
        assertThatThrownBy(() -> engine.placeOrder(null))
                .isInstanceOf(ExchangeException.class).hasMessageContaining("required");
        assertThatThrownBy(() -> engine.placeOrder(OrderRequest.limit("", SYMBOL, Side.BUY, d("1"), d("1"))))
                .isInstanceOf(ExchangeException.class).hasMessageContaining("userId");
        assertThatThrownBy(() -> engine.placeOrder(OrderRequest.limit("alice", "DOGE-USDT", Side.BUY, d("1"), d("1"))))
                .isInstanceOf(ExchangeException.class).hasMessageContaining("Unknown symbol");
        assertThatThrownBy(() -> engine.placeOrder(new OrderRequest("alice", SYMBOL, null, OrderType.LIMIT, TimeInForce.GTC, d("1"), d("1"), null)))
                .isInstanceOf(ExchangeException.class).hasMessageContaining("side");
        assertThatThrownBy(() -> limit("alice", Side.BUY, "0", "1"))
                .isInstanceOf(ExchangeException.class).hasMessageContaining("price");
        assertThatThrownBy(() -> limit("alice", Side.BUY, "-1", "1"))
                .isInstanceOf(ExchangeException.class).hasMessageContaining("price");
        assertThatThrownBy(() -> limit("alice", Side.BUY, "1", "0"))
                .isInstanceOf(ExchangeException.class).hasMessageContaining("quantity");
        assertThatThrownBy(() -> limit("alice", Side.BUY, "1.123456789", "1"))
                .isInstanceOf(ExchangeException.class).hasMessageContaining("decimal places");
        assertThatThrownBy(() -> engine.placeOrder(new OrderRequest("alice", SYMBOL, Side.BUY, OrderType.LIMIT, TimeInForce.GTC, null, d("1"), null)))
                .isInstanceOf(ExchangeException.class).hasMessageContaining("price");
        assertThatThrownBy(() -> engine.placeOrder(new OrderRequest("alice", SYMBOL, Side.BUY, OrderType.MARKET, TimeInForce.IOC, d("100"), d("1"), null)))
                .isInstanceOf(ExchangeException.class).hasMessageContaining("must not specify a price");
        assertThatThrownBy(() -> engine.placeOrder(new OrderRequest("alice", SYMBOL, Side.BUY, OrderType.MARKET, TimeInForce.GTC, null, d("1"), null)))
                .isInstanceOf(ExchangeException.class).hasMessageContaining("IOC");
        assertThatThrownBy(() -> engine.getOrderBook(SYMBOL, 0)).isInstanceOf(ExchangeException.class);
        assertThatThrownBy(() -> engine.getOrderBook(SYMBOL, 201)).isInstanceOf(ExchangeException.class);
        assertThatThrownBy(() -> engine.getOrderBook("NOPE", 10)).isInstanceOf(ExchangeException.class);
        assertThat(engine.getOrder(42L)).isEmpty();
        assertThat(engine.getOpenOrders(SYMBOL)).isEmpty();
    }
}
