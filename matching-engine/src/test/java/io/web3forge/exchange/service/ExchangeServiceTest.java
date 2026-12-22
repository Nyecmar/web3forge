package io.web3forge.exchange.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.web3forge.exchange.engine.MatchingEngine;
import io.web3forge.exchange.model.AccountSnapshot;
import io.web3forge.exchange.model.ExchangeException;
import io.web3forge.exchange.model.MarketConfig;
import io.web3forge.exchange.model.MarketSummary;
import io.web3forge.exchange.model.OrderRequest;
import io.web3forge.exchange.model.OrderStatus;
import io.web3forge.exchange.model.OrderType;
import io.web3forge.exchange.model.OrderView;
import io.web3forge.exchange.model.PlaceOrderResult;
import io.web3forge.exchange.model.Side;
import io.web3forge.exchange.model.StpMode;
import io.web3forge.exchange.model.TimeInForce;
import io.web3forge.exchange.model.Trade;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ExchangeServiceTest {

    private static final String SYMBOL = "ETH-USDT";
    private static final String ETH = "ETH";
    private static final String USDT = "USDT";
    private static final BigDecimal MAKER_FEE = new BigDecimal("0.0002");
    private static final BigDecimal TAKER_FEE = new BigDecimal("0.0005");

    private ExchangeService exchange;

    @BeforeEach
    void setUp() {
        MarketConfig ethUsdt = new MarketConfig(SYMBOL, ETH, USDT, 2, 4, new BigDecimal("0.001"), new BigDecimal("10"));
        MarketConfig btcUsdt = new MarketConfig("BTC-USDT", "BTC", USDT, 2, 5, new BigDecimal("0.00001"), new BigDecimal("10"));
        MatchingEngine engine = new MatchingEngine(List.of(SYMBOL, "BTC-USDT"));
        exchange = new ExchangeService(engine, List.of(ethUsdt, btcUsdt), MAKER_FEE, TAKER_FEE);
    }

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    private PlaceOrderResult limit(String user, Side side, String price, String qty) {
        return exchange.placeOrder(OrderRequest.limit(user, SYMBOL, side, d(price), d(qty)));
    }

    private PlaceOrderResult limit(String user, Side side, TimeInForce tif, String price, String qty) {
        return exchange.placeOrder(OrderRequest.limit(user, SYMBOL, side, tif, d(price), d(qty)));
    }

    private PlaceOrderResult market(String user, Side side, String qty) {
        return exchange.placeOrder(OrderRequest.market(user, SYMBOL, side, d(qty)));
    }

    private BigDecimal available(String user, String asset) {
        return exchange.getAccount(user).available().getOrDefault(asset, BigDecimal.ZERO);
    }

    private BigDecimal frozen(String user, String asset) {
        return exchange.getAccount(user).frozen().getOrDefault(asset, BigDecimal.ZERO);
    }

    private BigDecimal total(String user, String asset) {
        return exchange.getAccount(user).total().getOrDefault(asset, BigDecimal.ZERO);
    }

    private void fund(String user, String eth, String usdt) {
        if (eth != null) {
            exchange.deposit(user, ETH, d(eth));
        }
        if (usdt != null) {
            exchange.deposit(user, USDT, d(usdt));
        }
    }

    @Test
    void takerBuySettlesAgainstRestingMakerWithFees() {
        fund("alice", "10", null);
        fund("bob", null, "30000");

        PlaceOrderResult maker = limit("alice", Side.SELL, "2000", "2");
        assertThat(maker.order().status()).isEqualTo(OrderStatus.NEW);
        assertThat(available("alice", ETH)).isEqualByComparingTo("8");
        assertThat(frozen("alice", ETH)).isEqualByComparingTo("2");

        PlaceOrderResult taker = limit("bob", Side.BUY, "2000", "1");
        assertThat(taker.order().status()).isEqualTo(OrderStatus.FILLED);
        assertThat(taker.trades()).hasSize(1);

        // Bob (taker): pays 2000 notional + 0.05% taker fee = 1 USDT, receives 1 ETH.
        assertThat(available("bob", USDT)).isEqualByComparingTo("27999");
        assertThat(frozen("bob", USDT)).isEqualByComparingTo("0");
        assertThat(available("bob", ETH)).isEqualByComparingTo("1");
        assertThat(frozen("bob", ETH)).isEqualByComparingTo("0");

        // Alice (maker): 1 ETH still frozen, receives 2000 - 0.02% maker fee (0.4 USDT).
        assertThat(available("alice", ETH)).isEqualByComparingTo("8");
        assertThat(frozen("alice", ETH)).isEqualByComparingTo("1");
        assertThat(available("alice", USDT)).isEqualByComparingTo("1999.6");
        assertThat(exchange.getOrder(maker.order().id()).status()).isEqualTo(OrderStatus.PARTIALLY_FILLED);

        // Fees are collected in quote currency.
        AccountSnapshot fees = exchange.getAccount(ExchangeService.FEE_ACCOUNT);
        assertThat(fees.total().get(USDT)).isEqualByComparingTo("1.4");
        assertThat(fees.total()).doesNotContainKey(ETH);

        // Conservation: no value created or destroyed.
        assertThat(total("alice", ETH).add(total("bob", ETH))).isEqualByComparingTo("10");
        assertThat(total("alice", USDT).add(total("bob", USDT)).add(fees.total().get(USDT))).isEqualByComparingTo("30000");
    }

    @Test
    void restingBidSettlesAsMakerWhenFilledLaterAndRefundsExcessFreeze() {
        fund("alice", "1", null);
        fund("bob", null, "30000");

        PlaceOrderResult bid = limit("bob", Side.BUY, "1900", "1");
        assertThat(bid.order().status()).isEqualTo(OrderStatus.NEW);
        // Frozen: 1900 * 1.0005 + 0.0001 rounding buffer.
        BigDecimal expectedFreeze = new BigDecimal("1900.9501");
        assertThat(frozen("bob", USDT)).isEqualByComparingTo(expectedFreeze);
        assertThat(available("bob", USDT)).isEqualByComparingTo(new BigDecimal("30000").subtract(expectedFreeze));

        PlaceOrderResult sell = market("alice", Side.SELL, "1");
        assertThat(sell.order().status()).isEqualTo(OrderStatus.FILLED);
        Trade trade = sell.trades().get(0);
        assertThat(trade.price()).isEqualByComparingTo("1900");
        assertThat(trade.takerSide()).isEqualTo(Side.SELL);

        // Bob is maker: fee = 1900 * 0.02% = 0.38; all remaining frozen quote is released.
        assertThat(frozen("bob", USDT)).isEqualByComparingTo("0");
        assertThat(available("bob", USDT)).isEqualByComparingTo("28099.62");
        assertThat(available("bob", ETH)).isEqualByComparingTo("1");
        assertThat(exchange.getOrder(bid.order().id()).status()).isEqualTo(OrderStatus.FILLED);

        // Alice is taker: fee = 1900 * 0.05% = 0.95; receives 1899.05.
        assertThat(available("alice", USDT)).isEqualByComparingTo("1899.05");
        assertThat(frozen("alice", ETH)).isEqualByComparingTo("0");
        assertThat(available("alice", ETH)).isEqualByComparingTo("0");
        assertThat(total(ExchangeService.FEE_ACCOUNT, USDT)).isEqualByComparingTo("1.33");
    }

    @Test
    void marketBuyFreezesEstimatedCostAcrossLevelsAndRefundsChange() {
        fund("alice", "5", null);
        fund("bob", null, "30000");
        limit("alice", Side.SELL, "2000", "1");
        limit("alice", Side.SELL, "2010", "1");

        PlaceOrderResult buy = market("bob", Side.BUY, "1.5");
        assertThat(buy.order().status()).isEqualTo(OrderStatus.FILLED);
        assertThat(buy.trades()).hasSize(2);
        // Cost = 1 * 2000 + 0.5 * 2010 = 3005; taker fee = 1.5025.
        assertThat(available("bob", ETH)).isEqualByComparingTo("1.5");
        assertThat(available("bob", USDT)).isEqualByComparingTo("26993.4975");
        assertThat(frozen("bob", USDT)).isEqualByComparingTo("0");
        assertThat(total(ExchangeService.FEE_ACCOUNT, USDT)).isEqualByComparingTo("2.1035"); // 1.5025 taker + 0.601 maker
        // Alice's remaining ask stays open with 0.5 ETH frozen.
        assertThat(frozen("alice", ETH)).isEqualByComparingTo("0.5");
        assertThat(available("alice", USDT)).isEqualByComparingTo("3004.399"); // 3005 - 3005 * 0.0002
    }

    @Test
    void rejectsOrdersWithInsufficientBalanceWithoutChangingState() {
        fund("alice", "1", null);
        fund("bob", null, "100");

        // Bob cannot afford a 1 ETH market buy at 2000.
        limit("alice", Side.SELL, "2000", "1");
        assertThatThrownBy(() -> market("bob", Side.BUY, "1"))
                .isInstanceOf(ExchangeException.class)
                .satisfies(e -> assertThat(((ExchangeException) e).getCode()).isEqualTo(ExchangeException.INSUFFICIENT_BALANCE));
        assertThat(exchange.getAccount("bob").available()).containsOnlyKeys(USDT);
        assertThat(available("bob", USDT)).isEqualByComparingTo("100");
        assertThat(exchange.getAccount("bob").frozen()).isEmpty();
        assertThat(exchange.getOpenOrders("bob", SYMBOL)).isEmpty();

        // Carol has no ETH at all.
        assertThatThrownBy(() -> limit("carol", Side.SELL, "2000", "0.5"))
                .isInstanceOf(ExchangeException.class)
                .satisfies(e -> assertThat(((ExchangeException) e).getCode()).isEqualTo(ExchangeException.INSUFFICIENT_BALANCE));
        assertThat(exchange.getAccount("carol").total()).isEmpty();

        // Bob's 100 USDT is also not enough to freeze a 1 ETH limit bid at 2000.
        assertThatThrownBy(() -> limit("bob", Side.BUY, "2000", "1"))
                .isInstanceOf(ExchangeException.class);
        assertThat(exchange.getOpenOrders("bob", SYMBOL)).isEmpty();
        assertThat(exchange.getOrderBook(SYMBOL, 10).bids()).isEmpty();
    }

    @Test
    void cancelReleasesFrozenFundsAndEnforcesOwnership() {
        fund("alice", "5", null);
        fund("bob", null, "30000");
        PlaceOrderResult bid = limit("bob", Side.BUY, "1900", "2");
        BigDecimal frozenBefore = frozen("bob", USDT);
        assertThat(frozenBefore).isEqualByComparingTo("3801.9001");

        assertThatThrownBy(() -> exchange.cancelOrder("alice", bid.order().id()))
                .isInstanceOf(ExchangeException.class)
                .satisfies(e -> assertThat(((ExchangeException) e).getCode()).isEqualTo(ExchangeException.ORDER_NOT_OWNED));

        OrderView canceled = exchange.cancelOrder("bob", bid.order().id());
        assertThat(canceled.status()).isEqualTo(OrderStatus.CANCELED);
        assertThat(frozen("bob", USDT)).isEqualByComparingTo("0");
        assertThat(available("bob", USDT)).isEqualByComparingTo("30000");
        assertThat(exchange.getOrderBook(SYMBOL, 10).bids()).isEmpty();

        assertThatThrownBy(() -> exchange.cancelOrder("bob", bid.order().id()))
                .isInstanceOf(ExchangeException.class)
                .satisfies(e -> assertThat(((ExchangeException) e).getCode()).isEqualTo(ExchangeException.ORDER_NOT_OPEN));
        assertThatThrownBy(() -> exchange.cancelOrder("bob", 123456L))
                .isInstanceOf(ExchangeException.class)
                .satisfies(e -> assertThat(((ExchangeException) e).getCode()).isEqualTo(ExchangeException.ORDER_NOT_FOUND));

        // Sell side: cancelling releases the remaining base currency.
        PlaceOrderResult ask = limit("alice", Side.SELL, "2100", "3");
        assertThat(frozen("alice", ETH)).isEqualByComparingTo("3");
        exchange.cancelOrder("alice", ask.order().id());
        assertThat(frozen("alice", ETH)).isEqualByComparingTo("0");
        assertThat(available("alice", ETH)).isEqualByComparingTo("5");
    }

    @Test
    void iocAndFokOrdersOnlyChargeWhatWasExecuted() {
        fund("alice", "5", null);
        fund("bob", null, "30000");
        limit("alice", Side.SELL, "2000", "1");

        PlaceOrderResult ioc = limit("bob", Side.BUY, TimeInForce.IOC, "2000", "2");
        assertThat(ioc.order().status()).isEqualTo(OrderStatus.EXPIRED);
        assertThat(ioc.order().filledQuantity()).isEqualByComparingTo("1");
        assertThat(available("bob", ETH)).isEqualByComparingTo("1");
        assertThat(available("bob", USDT)).isEqualByComparingTo("27999");
        assertThat(frozen("bob", USDT)).isEqualByComparingTo("0");

        // FOK with insufficient depth leaves balances untouched.
        limit("alice", Side.SELL, "2000", "1");
        PlaceOrderResult fok = limit("bob", Side.BUY, TimeInForce.FOK, "2000", "2");
        assertThat(fok.order().status()).isEqualTo(OrderStatus.EXPIRED);
        assertThat(fok.trades()).isEmpty();
        assertThat(available("bob", USDT)).isEqualByComparingTo("27999");
        assertThat(frozen("bob", USDT)).isEqualByComparingTo("0");
        assertThat(available("bob", ETH)).isEqualByComparingTo("1");
        assertThat(exchange.getOrderBook(SYMBOL, 10).asks()).hasSize(1);
    }

    @Test
    void postOnlyRejectionAndSelfTradeCancellationReleaseFrozenFunds() {
        fund("alice", "5", "10000");
        fund("bob", null, "30000");
        limit("alice", Side.SELL, "2000", "1");

        PlaceOrderResult postOnly = limit("bob", Side.BUY, TimeInForce.POST_ONLY, "2000", "1");
        assertThat(postOnly.order().status()).isEqualTo(OrderStatus.REJECTED);
        assertThat(frozen("bob", USDT)).isEqualByComparingTo("0");
        assertThat(available("bob", USDT)).isEqualByComparingTo("30000");

        // Alice tries to buy her own ask: the taker is cancelled and her quote freeze is released.
        PlaceOrderResult selfTrade = limit("alice", Side.BUY, "2000", "1");
        assertThat(selfTrade.order().status()).isEqualTo(OrderStatus.CANCELED);
        assertThat(selfTrade.order().rejectReason()).isEqualTo("SELF_TRADE_PREVENTED");
        assertThat(selfTrade.trades()).isEmpty();
        assertThat(available("alice", USDT)).isEqualByComparingTo("10000");
        assertThat(frozen("alice", USDT)).isEqualByComparingTo("0");
        assertThat(frozen("alice", ETH)).isEqualByComparingTo("1"); // her ask is still resting
        assertThat(exchange.getOrderBook(SYMBOL, 10).asks()).hasSize(1);
    }

    @Test
    void selfTradeAllowedSettlesBothSidesAndChargesBothFees() {
        fund("alice", "2", "10000");
        limit("alice", Side.SELL, "2000", "1");
        PlaceOrderResult self = exchange.placeOrder(new OrderRequest(
                "alice", SYMBOL, Side.BUY, OrderType.LIMIT, TimeInForce.GTC, d("2000"), d("1"), StpMode.NONE));

        assertThat(self.order().status()).isEqualTo(OrderStatus.FILLED);
        assertThat(self.trades()).hasSize(1);
        // ETH: 1 frozen for the sell, 1 bought, 1 released from sell proceeds -> total still 2.
        assertThat(total("alice", ETH)).isEqualByComparingTo("2");
        assertThat(frozen("alice", ETH)).isEqualByComparingTo("0");
        assertThat(frozen("alice", USDT)).isEqualByComparingTo("0");
        // USDT: pays 2000 + 1.0 taker fee, receives 2000 - 0.4 maker fee -> net -1.4.
        assertThat(available("alice", USDT)).isEqualByComparingTo("9998.6");
        assertThat(total(ExchangeService.FEE_ACCOUNT, USDT)).isEqualByComparingTo("1.4");
    }

    @Test
    void modifyOrderCancelsAndReplacesWhileAdjustingFrozenFunds() {
        fund("bob", null, "30000");
        PlaceOrderResult original = limit("bob", Side.BUY, "1900", "1");
        assertThat(frozen("bob", USDT)).isEqualByComparingTo("1900.9501");

        PlaceOrderResult modified = exchange.modifyOrder("bob", original.order().id(), d("1800"), d("2"));
        assertThat(exchange.getOrder(original.order().id()).status()).isEqualTo(OrderStatus.CANCELED);
        assertThat(modified.order().status()).isEqualTo(OrderStatus.NEW);
        assertThat(modified.order().price()).isEqualByComparingTo("1800");
        assertThat(modified.order().quantity()).isEqualByComparingTo("2");
        assertThat(modified.order().id()).isNotEqualTo(original.order().id());

        BigDecimal expectedFreeze = new BigDecimal("3601.8001"); // 1800 * 2 * 1.0005 + buffer
        assertThat(frozen("bob", USDT)).isEqualByComparingTo(expectedFreeze);
        assertThat(available("bob", USDT)).isEqualByComparingTo(new BigDecimal("30000").subtract(expectedFreeze));
        assertThat(exchange.getOrderBook(SYMBOL, 10).bids()).hasSize(1);

        assertThatThrownBy(() -> exchange.modifyOrder("alice", modified.order().id(), d("1700"), d("1")))
                .isInstanceOf(ExchangeException.class)
                .satisfies(e -> assertThat(((ExchangeException) e).getCode()).isEqualTo(ExchangeException.ORDER_NOT_OWNED));
        // A replacement that cannot be funded leaves the original order cancelled.
        assertThatThrownBy(() -> exchange.modifyOrder("bob", modified.order().id(), d("1800"), d("1000")))
                .isInstanceOf(ExchangeException.class)
                .satisfies(e -> assertThat(((ExchangeException) e).getCode()).isEqualTo(ExchangeException.INSUFFICIENT_BALANCE));
        assertThat(exchange.getOrder(modified.order().id()).status()).isEqualTo(OrderStatus.CANCELED);
        assertThat(frozen("bob", USDT)).isEqualByComparingTo("0");
        assertThat(available("bob", USDT)).isEqualByComparingTo("30000");
    }

    @Test
    void validatesMarketRulesAndOrderShape() {
        fund("alice", "100", "1000000");
        fund("bob", "100", "1000000");

        // Minimum quantity 0.001.
        assertThatThrownBy(() -> limit("alice", Side.BUY, "2000", "0.0001"))
                .isInstanceOf(ExchangeException.class).hasMessageContaining("minimum");
        // Price scale 2 for ETH-USDT.
        assertThatThrownBy(() -> limit("alice", Side.BUY, "2000.123", "1"))
                .isInstanceOf(ExchangeException.class).hasMessageContaining("decimal places");
        // Quantity scale 4 for ETH-USDT.
        assertThatThrownBy(() -> limit("alice", Side.BUY, "2000", "1.12345"))
                .isInstanceOf(ExchangeException.class).hasMessageContaining("decimal places");
        // Minimum notional 10 USDT: 0.001 * 100 = 0.1.
        assertThatThrownBy(() -> limit("alice", Side.BUY, "100", "0.001"))
                .isInstanceOf(ExchangeException.class).hasMessageContaining("notional");
        // Market orders cannot carry a price or a resting time-in-force.
        assertThatThrownBy(() -> exchange.placeOrder(new OrderRequest(
                "alice", SYMBOL, Side.BUY, OrderType.MARKET, TimeInForce.IOC, d("2000"), d("1"), null)))
                .isInstanceOf(ExchangeException.class).hasMessageContaining("price");
        assertThatThrownBy(() -> exchange.placeOrder(new OrderRequest(
                "alice", SYMBOL, Side.BUY, OrderType.MARKET, TimeInForce.GTC, null, d("1"), null)))
                .isInstanceOf(ExchangeException.class).hasMessageContaining("IOC");
        // Unknown symbol, unknown side, reserved account, empty user.
        assertThatThrownBy(() -> exchange.placeOrder(OrderRequest.limit("alice", "DOGE-USDT", Side.BUY, d("1"), d("1"))))
                .isInstanceOf(ExchangeException.class)
                .satisfies(e -> assertThat(((ExchangeException) e).getCode()).isEqualTo(ExchangeException.UNKNOWN_SYMBOL));
        assertThatThrownBy(() -> exchange.placeOrder(new OrderRequest("alice", SYMBOL, null, OrderType.LIMIT, TimeInForce.GTC, d("2000"), d("1"), null)))
                .isInstanceOf(ExchangeException.class);
        assertThatThrownBy(() -> limit(ExchangeService.FEE_ACCOUNT, Side.BUY, "2000", "1"))
                .isInstanceOf(ExchangeException.class).hasMessageContaining("reserved");
        assertThatThrownBy(() -> limit("  ", Side.BUY, "2000", "1"))
                .isInstanceOf(ExchangeException.class);
        assertThatThrownBy(() -> exchange.placeOrder(null)).isInstanceOf(ExchangeException.class);
        assertThat(exchange.getAccount("alice").frozen()).isEmpty();
    }

    @Test
    void depositAndWithdrawRespectAvailableFunds() {
        fund("alice", "2", "5000");
        assertThat(available("alice", ETH)).isEqualByComparingTo("2");
        assertThat(total("alice", USDT)).isEqualByComparingTo("5000");

        AccountSnapshot afterWithdraw = exchange.withdraw("alice", "usdt", d("1500"));
        assertThat(afterWithdraw.available().get(USDT)).isEqualByComparingTo("3500");
        assertThat(afterWithdraw.total().get(ETH)).isEqualByComparingTo("2");

        // Freeze 1 ETH in an ask, then try to withdraw 2 ETH: only 1 is available.
        limit("alice", Side.SELL, "3000", "1");
        assertThatThrownBy(() -> exchange.withdraw("alice", ETH, d("2")))
                .isInstanceOf(ExchangeException.class)
                .satisfies(e -> assertThat(((ExchangeException) e).getCode()).isEqualTo(ExchangeException.INSUFFICIENT_BALANCE));
        assertThat(exchange.withdraw("alice", ETH, d("1")).total().get(ETH)).isEqualByComparingTo("1");
        assertThat(frozen("alice", ETH)).isEqualByComparingTo("1");

        assertThatThrownBy(() -> exchange.withdraw("alice", USDT, d("999999"))).isInstanceOf(ExchangeException.class);
        assertThatThrownBy(() -> exchange.deposit("alice", "USDT", d("-1"))).isInstanceOf(ExchangeException.class);
        assertThatThrownBy(() -> exchange.deposit("alice", "USDT", d("0"))).isInstanceOf(ExchangeException.class);
        assertThatThrownBy(() -> exchange.deposit("alice", "bad asset!", d("1"))).isInstanceOf(ExchangeException.class);
        assertThatThrownBy(() -> exchange.deposit(ExchangeService.FEE_ACCOUNT, USDT, d("1"))).isInstanceOf(ExchangeException.class);
        assertThatThrownBy(() -> exchange.deposit("alice", USDT, d("1.123456789"))).isInstanceOf(ExchangeException.class);
    }

    @Test
    void exposesTradesMarketStatisticsAndOpenOrders() {
        fund("alice", "10", null);
        fund("bob", null, "100000");

        limit("alice", Side.SELL, "2000", "2");
        limit("alice", Side.SELL, "2010", "1");
        limit("bob", Side.BUY, "2000", "1"); // 1 @ 2000
        limit("bob", Side.BUY, "2010", "3"); // sweeps 1 @ 2000 and 1 @ 2010, rests 1 @ 2010

        List<Trade> trades = exchange.getTrades(SYMBOL, 10);
        assertThat(trades).hasSize(3);
        assertThat(trades.get(0).price()).isEqualByComparingTo("2010"); // newest first
        assertThat(trades.get(1).price()).isEqualByComparingTo("2000");
        assertThat(trades.get(2).price()).isEqualByComparingTo("2000");
        assertThat(exchange.getTrades(SYMBOL, 1)).hasSize(1);
        assertThatThrownBy(() -> exchange.getTrades(SYMBOL, 0)).isInstanceOf(ExchangeException.class);

        MarketSummary summary = exchange.getMarkets().stream().filter(m -> m.symbol().equals(SYMBOL)).findFirst().orElseThrow();
        assertThat(summary.lastPrice()).isEqualByComparingTo("2010");
        assertThat(summary.high()).isEqualByComparingTo("2010");
        assertThat(summary.low()).isEqualByComparingTo("2000");
        assertThat(summary.baseVolume()).isEqualByComparingTo("3");
        assertThat(summary.quoteVolume()).isEqualByComparingTo("6010");
        assertThat(summary.tradeCount()).isEqualTo(3);
        assertThat(summary.lastTradeTime()).isPositive();
        assertThat(exchange.getMarkets()).hasSize(2);

        List<OrderView> bobOpen = exchange.getOpenOrders("bob", SYMBOL);
        assertThat(bobOpen).hasSize(1);
        assertThat(bobOpen.get(0).status()).isEqualTo(OrderStatus.PARTIALLY_FILLED);
        assertThat(bobOpen.get(0).remainingQuantity()).isEqualByComparingTo("1");
        assertThat(exchange.getOpenOrders("alice", null)).isEmpty();
        assertThat(exchange.getOpenOrders("bob", null)).hasSize(1);
        assertThat(exchange.getOrderBook(SYMBOL, 5).bids()).hasSize(1);
        assertThat(exchange.getOrderBook(SYMBOL, 5).asks()).isEmpty();
        assertThat(exchange.market(SYMBOL).baseAsset()).isEqualTo(ETH);
    }

    @Test
    void concurrentTradingConservesAssetsAndReleasesAllFundsAfterCancellation() throws Exception {
        int traders = 5;
        int ordersPerTrader = 120;
        BigDecimal initialEth = new BigDecimal("500");
        BigDecimal initialUsdt = new BigDecimal("2000000");
        for (int i = 0; i < traders; i++) {
            fund("trader" + i, initialEth.toPlainString(), initialUsdt.toPlainString());
        }

        ExecutorService pool = Executors.newFixedThreadPool(traders);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger accepted = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < traders; t++) {
            final int traderId = t;
            futures.add(pool.submit(() -> {
                String user = "trader" + traderId;
                try {
                    start.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                for (int i = 0; i < ordersPerTrader; i++) {
                    int seed = traderId * 31 + i;
                    Side side = (seed % 2 == 0) ? Side.BUY : Side.SELL;
                    // Prices oscillate between 99 and 101 so buys and sells keep crossing.
                    BigDecimal price = new BigDecimal(99 + (seed % 3));
                    BigDecimal qty = new BigDecimal(1 + (seed % 4));
                    try {
                        if (i % 17 == 0) {
                            exchange.placeOrder(OrderRequest.market(user, SYMBOL, side, qty));
                        } else {
                            exchange.placeOrder(OrderRequest.limit(user, SYMBOL, side, price, qty));
                        }
                        accepted.incrementAndGet();
                    } catch (ExchangeException e) {
                        // Insufficient balance under contention is an expected, clean rejection.
                        assertThat(e.getCode()).isIn(ExchangeException.INSUFFICIENT_BALANCE, ExchangeException.INVALID_ORDER);
                    }
                }
            }));
        }
        start.countDown();
        for (Future<?> future : futures) {
            future.get(30, TimeUnit.SECONDS);
        }
        pool.shutdownNow();

        assertThat(accepted.get()).isGreaterThan(100);
        assertThat(exchange.getTrades(SYMBOL, 500)).isNotEmpty();

        // No negative balances anywhere, and total assets are conserved.
        BigDecimal totalEth = BigDecimal.ZERO;
        BigDecimal totalUsdt = BigDecimal.ZERO;
        for (int i = 0; i < traders; i++) {
            String user = "trader" + i;
            AccountSnapshot snapshot = exchange.getAccount(user);
            snapshot.available().values().forEach(v -> assertThat(v).isGreaterThanOrEqualTo(BigDecimal.ZERO));
            snapshot.frozen().values().forEach(v -> assertThat(v).isGreaterThanOrEqualTo(BigDecimal.ZERO));
            totalEth = totalEth.add(snapshot.total().getOrDefault(ETH, BigDecimal.ZERO));
            totalUsdt = totalUsdt.add(snapshot.total().getOrDefault(USDT, BigDecimal.ZERO));
        }
        BigDecimal feeUsdt = exchange.getAccount(ExchangeService.FEE_ACCOUNT).total().getOrDefault(USDT, BigDecimal.ZERO);
        assertThat(totalEth).isEqualByComparingTo(initialEth.multiply(BigDecimal.valueOf(traders)));
        assertThat(totalUsdt.add(feeUsdt)).isEqualByComparingTo(initialUsdt.multiply(BigDecimal.valueOf(traders)));
        assertThat(feeUsdt).isGreaterThan(BigDecimal.ZERO);

        // Cancel every resting order: all frozen funds must return to available.
        for (int i = 0; i < traders; i++) {
            String user = "trader" + i;
            for (OrderView open : exchange.getOpenOrders(user, null)) {
                exchange.cancelOrder(user, open.id());
            }
        }
        BigDecimal finalEth = BigDecimal.ZERO;
        BigDecimal finalUsdt = BigDecimal.ZERO;
        for (int i = 0; i < traders; i++) {
            AccountSnapshot snapshot = exchange.getAccount("trader" + i);
            assertThat(snapshot.frozen()).isEmpty();
            assertThat(exchange.getOpenOrders("trader" + i, null)).isEmpty();
            finalEth = finalEth.add(snapshot.total().getOrDefault(ETH, BigDecimal.ZERO));
            finalUsdt = finalUsdt.add(snapshot.total().getOrDefault(USDT, BigDecimal.ZERO));
        }
        // All frozen funds went back to available; fees stay in the fee account so totals are conserved.
        assertThat(finalEth).isEqualByComparingTo(initialEth.multiply(BigDecimal.valueOf(traders)));
        assertThat(finalUsdt.add(exchange.getAccount(ExchangeService.FEE_ACCOUNT).total().get(USDT)))
                .isEqualByComparingTo(initialUsdt.multiply(BigDecimal.valueOf(traders)));
    }
}
