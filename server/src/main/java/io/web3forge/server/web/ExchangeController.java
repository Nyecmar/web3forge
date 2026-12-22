package io.web3forge.server.web;

import io.web3forge.exchange.model.AccountSnapshot;
import io.web3forge.exchange.model.MarketSummary;
import io.web3forge.exchange.model.OrderBookSnapshot;
import io.web3forge.exchange.model.OrderRequest;
import io.web3forge.exchange.model.OrderView;
import io.web3forge.exchange.model.PlaceOrderResult;
import io.web3forge.exchange.model.Trade;
import io.web3forge.exchange.service.ExchangeService;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST API of the demo spot exchange: markets, order book, trades, order entry/cancel/modify,
 * accounts and the demo faucet/withdraw operations.
 */
@RestController
@RequestMapping("/api/v1/exchange")
public class ExchangeController {

    private final ExchangeService exchange;

    public ExchangeController(ExchangeService exchange) {
        this.exchange = exchange;
    }

    @GetMapping("/markets")
    public MarketsResponse markets() {
        return new MarketsResponse(exchange.makerFeeRate(), exchange.takerFeeRate(), exchange.getMarkets());
    }

    @GetMapping("/orderbook/{symbol}")
    public OrderBookSnapshot orderBook(@PathVariable String symbol, @RequestParam(defaultValue = "20") int depth) {
        return exchange.getOrderBook(symbol, depth);
    }

    @GetMapping("/trades/{symbol}")
    public List<Trade> trades(@PathVariable String symbol, @RequestParam(defaultValue = "50") int limit) {
        return exchange.getTrades(symbol, limit);
    }

    @PostMapping("/orders")
    public PlaceOrderResult placeOrder(@RequestBody OrderRequest request) {
        return exchange.placeOrder(request);
    }

    @DeleteMapping("/orders/{orderId}")
    public OrderView cancelOrder(@PathVariable long orderId, @RequestParam String userId) {
        return exchange.cancelOrder(userId, orderId);
    }

    @PostMapping("/orders/{orderId}/modify")
    public PlaceOrderResult modifyOrder(@PathVariable long orderId, @RequestParam String userId, @RequestBody ModifyRequest request) {
        if (request == null) {
            throw new io.web3forge.exchange.model.ExchangeException(
                    io.web3forge.exchange.model.ExchangeException.INVALID_MODIFY, "Request body is required");
        }
        return exchange.modifyOrder(userId, orderId, request.price(), request.quantity());
    }

    @GetMapping("/orders/{orderId}")
    public OrderView order(@PathVariable long orderId) {
        return exchange.getOrder(orderId);
    }

    @GetMapping("/orders")
    public List<OrderView> openOrders(@RequestParam String userId, @RequestParam(required = false) String symbol) {
        return exchange.getOpenOrders(userId, symbol);
    }

    @GetMapping("/accounts/{userId}")
    public AccountSnapshot account(@PathVariable String userId) {
        return exchange.getAccount(userId);
    }

    @PostMapping("/faucet")
    public AccountSnapshot faucet(@RequestBody FaucetRequest request) {
        if (request == null) {
            throw new io.web3forge.exchange.model.ExchangeException(
                    io.web3forge.exchange.model.ExchangeException.INVALID_AMOUNT, "Request body is required");
        }
        return exchange.deposit(request.userId(), request.asset(), request.amount());
    }

    @PostMapping("/withdraw")
    public AccountSnapshot withdraw(@RequestBody FaucetRequest request) {
        if (request == null) {
            throw new io.web3forge.exchange.model.ExchangeException(
                    io.web3forge.exchange.model.ExchangeException.INVALID_AMOUNT, "Request body is required");
        }
        return exchange.withdraw(request.userId(), request.asset(), request.amount());
    }

    // ------------------------------------------------------------------ DTOs

    public record MarketsResponse(BigDecimal makerFeeRate, BigDecimal takerFeeRate, List<MarketSummary> markets) {
    }

    public record ModifyRequest(BigDecimal price, BigDecimal quantity) {
    }

    public record FaucetRequest(String userId, String asset, BigDecimal amount) {
    }
}
