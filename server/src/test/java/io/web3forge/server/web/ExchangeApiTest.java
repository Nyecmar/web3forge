package io.web3forge.server.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = "web3forge.demo.liquidity=false")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class ExchangeApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private JsonNode call(MockHttpServletRequestBuilder builder, Object body, int expectedStatus) throws Exception {
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
        }
        MvcResult result = mockMvc.perform(builder).andExpect(status().is(expectedStatus)).andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private void faucet(String userId, String asset, String amount) throws Exception {
        Map<String, Object> body = Map.of("userId", userId, "asset", asset, "amount", new BigDecimal(amount));
        call(post("/api/v1/exchange/faucet"), body, 200);
    }

    private Map<String, Object> order(String userId, String symbol, String side, String type, String tif, String price, String qty) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("userId", userId);
        body.put("symbol", symbol);
        body.put("side", side);
        body.put("type", type);
        body.put("timeInForce", tif);
        body.put("price", price == null ? null : new BigDecimal(price));
        body.put("quantity", new BigDecimal(qty));
        return body;
    }

    @Test
    void exposesMarketsWithFeeConfiguration() throws Exception {
        JsonNode markets = call(get("/api/v1/exchange/markets"), null, 200);
        assertThat(markets.get("makerFeeRate").decimalValue()).isEqualByComparingTo("0.0002");
        assertThat(markets.get("takerFeeRate").decimalValue()).isEqualByComparingTo("0.0005");
        assertThat(markets.get("markets")).hasSize(3);
        assertThat(markets.get("markets").get(0).get("symbol").asText()).isEqualTo("BTC-USDT");
        assertThat(markets.get("markets").get(1).get("symbol").asText()).isEqualTo("ETH-USDT");
        assertThat(markets.get("markets").get(1).get("minNotional").decimalValue()).isEqualByComparingTo("10");
    }

    @Test
    void orderLifecycleSettlesBalancesAndPublishesMarketData() throws Exception {
        faucet("alice", "ETH", "10");
        faucet("bob", "USDT", "30000");

        // Maker rests an ask.
        JsonNode maker = call(post("/api/v1/exchange/orders"),
                order("alice", "eth-usdt", "SELL", "LIMIT", "GTC", "2000", "2"), 200);
        long makerId = maker.at("/order/id").asLong();
        assertThat(maker.at("/order/status").asText()).isEqualTo("NEW");
        assertThat(maker.at("/order/symbol").asText()).isEqualTo("ETH-USDT");
        assertThat(maker.get("trades")).isEmpty();

        JsonNode book = call(get("/api/v1/exchange/orderbook/ETH-USDT?depth=5"), null, 200);
        assertThat(book.get("asks")).hasSize(1);
        assertThat(book.at("/asks/0/price").decimalValue()).isEqualByComparingTo("2000");
        assertThat(book.at("/asks/0/quantity").decimalValue()).isEqualByComparingTo("2");
        assertThat(book.get("bids")).isEmpty();

        // Taker crosses the spread.
        JsonNode taker = call(post("/api/v1/exchange/orders"),
                order("bob", "ETH-USDT", "BUY", "LIMIT", "GTC", "2000", "1"), 200);
        assertThat(taker.at("/order/status").asText()).isEqualTo("FILLED");
        assertThat(taker.at("/order/filledQuantity").decimalValue()).isEqualByComparingTo("1");
        assertThat(taker.at("/trades/0/price").decimalValue()).isEqualByComparingTo("2000");
        assertThat(taker.at("/trades/0/quantity").decimalValue()).isEqualByComparingTo("1");
        assertThat(taker.at("/trades/0/quoteQuantity").decimalValue()).isEqualByComparingTo("2000");
        assertThat(taker.at("/trades/0/buyUserId").asText()).isEqualTo("bob");
        assertThat(taker.at("/trades/0/sellUserId").asText()).isEqualTo("alice");

        JsonNode trades = call(get("/api/v1/exchange/trades/ETH-USDT?limit=10"), null, 200);
        assertThat(trades).hasSize(1);
        assertThat(trades.get(0).get("id").asLong()).isPositive();

        JsonNode bob = call(get("/api/v1/exchange/accounts/bob"), null, 200);
        assertThat(bob.at("/available/USDT").decimalValue()).isEqualByComparingTo("27999");
        assertThat(bob.at("/available/ETH").decimalValue()).isEqualByComparingTo("1");
        assertThat(bob.get("frozen").size()).isZero();

        JsonNode alice = call(get("/api/v1/exchange/accounts/alice"), null, 200);
        assertThat(alice.at("/available/ETH").decimalValue()).isEqualByComparingTo("8");
        assertThat(alice.at("/frozen/ETH").decimalValue()).isEqualByComparingTo("1");
        assertThat(alice.at("/available/USDT").decimalValue()).isEqualByComparingTo("1999.6");

        JsonNode fees = call(get("/api/v1/exchange/accounts/EXCHANGE_FEES"), null, 200);
        assertThat(fees.at("/total/USDT").decimalValue()).isEqualByComparingTo("1.4");

        JsonNode openOrders = call(get("/api/v1/exchange/orders?userId=alice&symbol=ETH-USDT"), null, 200);
        assertThat(openOrders).hasSize(1);
        assertThat(openOrders.get(0).get("status").asText()).isEqualTo("PARTIALLY_FILLED");

        JsonNode single = call(get("/api/v1/exchange/orders/" + makerId), null, 200);
        assertThat(single.get("remainingQuantity").decimalValue()).isEqualByComparingTo("1");

        // Cancel the remainder; frozen ETH returns to available.
        JsonNode canceled = call(delete("/api/v1/exchange/orders/" + makerId + "?userId=alice"), null, 200);
        assertThat(canceled.get("status").asText()).isEqualTo("CANCELED");
        assertThat(canceled.get("filledQuantity").decimalValue()).isEqualByComparingTo("1");
        assertThat(canceled.get("remainingQuantity").decimalValue()).isEqualByComparingTo("1");

        alice = call(get("/api/v1/exchange/accounts/alice"), null, 200);
        assertThat(alice.at("/available/ETH").decimalValue()).isEqualByComparingTo("9");
        assertThat(alice.get("frozen").size()).isZero();

        book = call(get("/api/v1/exchange/orderbook/ETH-USDT"), null, 200);
        assertThat(book.get("asks")).isEmpty();
        assertThat(book.get("bids")).isEmpty();
        assertThat(book.at("/lastPrice").decimalValue()).isEqualByComparingTo("2000");

        JsonNode markets = call(get("/api/v1/exchange/markets"), null, 200);
        JsonNode eth = markets.get("markets").get(1);
        assertThat(eth.at("/lastPrice").decimalValue()).isEqualByComparingTo("2000");
        assertThat(eth.at("/baseVolume").decimalValue()).isEqualByComparingTo("1");
        assertThat(eth.at("/quoteVolume").decimalValue()).isEqualByComparingTo("2000");
        assertThat(eth.at("/tradeCount").asInt()).isEqualTo(1);
    }

    @Test
    void modifyOrderReplacesTheRestingOrder() throws Exception {
        faucet("alice", "ETH", "5");
        JsonNode maker = call(post("/api/v1/exchange/orders"),
                order("alice", "ETH-USDT", "SELL", "LIMIT", "GTC", "2000", "2"), 200);
        long orderId = maker.at("/order/id").asLong();

        JsonNode modified = call(post("/api/v1/exchange/orders/" + orderId + "/modify?userId=alice"),
                Map.of("price", new BigDecimal("2100"), "quantity", new BigDecimal("3")), 200);
        assertThat(modified.at("/order/status").asText()).isEqualTo("NEW");
        assertThat(modified.at("/order/price").decimalValue()).isEqualByComparingTo("2100");
        assertThat(modified.at("/order/quantity").decimalValue()).isEqualByComparingTo("3");
        assertThat(modified.at("/order/id").asLong()).isNotEqualTo(orderId);

        JsonNode old = call(get("/api/v1/exchange/orders/" + orderId), null, 200);
        assertThat(old.get("status").asText()).isEqualTo("CANCELED");

        JsonNode book = call(get("/api/v1/exchange/orderbook/ETH-USDT"), null, 200);
        assertThat(book.get("asks")).hasSize(1);
        assertThat(book.at("/asks/0/price").decimalValue()).isEqualByComparingTo("2100");
        assertThat(book.at("/asks/0/quantity").decimalValue()).isEqualByComparingTo("3");

        // Modifying someone else's order is rejected.
        JsonNode error = call(post("/api/v1/exchange/orders/" + modified.at("/order/id").asLong() + "/modify?userId=bob"),
                Map.of("price", new BigDecimal("2200"), "quantity", new BigDecimal("1")), 400);
        assertThat(error.get("code").asText()).isEqualTo("ORDER_NOT_OWNED");
    }

    @Test
    void returnsStructuredErrorsForInvalidRequests() throws Exception {
        JsonNode unknown = call(post("/api/v1/exchange/orders"),
                order("alice", "DOGE-USDT", "BUY", "LIMIT", "GTC", "1", "1"), 400);
        assertThat(unknown.get("code").asText()).isEqualTo("UNKNOWN_SYMBOL");
        assertThat(unknown.get("message").asText()).contains("DOGE-USDT");
        assertThat(unknown.get("timestamp").asLong()).isPositive();

        JsonNode poor = call(post("/api/v1/exchange/orders"),
                order("alice", "ETH-USDT", "BUY", "LIMIT", "GTC", "2000", "1"), 400);
        assertThat(poor.get("code").asText()).isEqualTo("INSUFFICIENT_BALANCE");

        JsonNode missingPrice = call(post("/api/v1/exchange/orders"),
                order("alice", "ETH-USDT", "BUY", "LIMIT", "GTC", null, "1"), 400);
        assertThat(missingPrice.get("code").asText()).isEqualTo("INVALID_ORDER");

        MvcResult malformed = mockMvc.perform(post("/api/v1/exchange/orders")
                        .contentType(MediaType.APPLICATION_JSON).content("{not-json"))
                .andExpect(status().isBadRequest()).andReturn();
        assertThat(objectMapper.readTree(malformed.getResponse().getContentAsString()).get("code").asText())
                .isEqualTo("INVALID_REQUEST");

        MvcResult missingParam = mockMvc.perform(delete("/api/v1/exchange/orders/1000001"))
                .andExpect(status().isBadRequest()).andReturn();
        assertThat(objectMapper.readTree(missingParam.getResponse().getContentAsString()).get("code").asText())
                .isEqualTo("INVALID_REQUEST");

        JsonNode notFound = call(delete("/api/v1/exchange/orders/1000001?userId=alice"), null, 400);
        assertThat(notFound.get("code").asText()).isEqualTo("ORDER_NOT_FOUND");

        JsonNode depth = call(get("/api/v1/exchange/orderbook/ETH-USDT?depth=0"), null, 400);
        assertThat(depth.get("code").asText()).isEqualTo("INVALID_ORDER");

        JsonNode orderMissing = call(get("/api/v1/exchange/orders/999999"), null, 400);
        assertThat(orderMissing.get("code").asText()).isEqualTo("ORDER_NOT_FOUND");

        JsonNode reserved = call(post("/api/v1/exchange/faucet"),
                Map.of("userId", "EXCHANGE_FEES", "asset", "USDT", "amount", new BigDecimal("1")), 400);
        assertThat(reserved.get("code").asText()).isEqualTo("INVALID_ORDER");

        JsonNode missingResource = call(get("/api/v1/exchange/does-not-exist"), null, 404);
        assertThat(missingResource.get("code").asText()).isEqualTo("NOT_FOUND");
    }
}
