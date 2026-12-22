package io.web3forge.server.ws;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ResponseEntity;

/**
 * End-to-end WebSocket test: subscribe, receive the initial snapshot, then observe live order book
 * and trade pushes caused by REST order entry.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "web3forge.demo.liquidity=false")
class WebSocketIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void streamsSnapshotOrderBookAndTrades() throws Exception {
        CollectingListener listener = new CollectingListener();
        WebSocket webSocket = HttpClient.newHttpClient()
                .newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws/exchange"), listener)
                .get(5, TimeUnit.SECONDS);
        try {
            JsonNode welcome = awaitType(listener, "welcome");
            assertThat(welcome.get("symbols")).hasSize(3);

            webSocket.sendText("{\"op\":\"subscribe\",\"symbol\":\"eth-usdt\"}", true);
            JsonNode snapshot = awaitType(listener, "snapshot");
            assertThat(snapshot.get("symbol").asText()).isEqualTo("ETH-USDT");
            assertThat(snapshot.at("/orderbook/bids")).isEmpty();
            assertThat(snapshot.at("/orderbook/asks")).isEmpty();
            assertThat(snapshot.get("trades")).isEmpty();
            assertThat(snapshot.get("takerFeeRate").decimalValue()).isEqualByComparingTo("0.0005");

            faucet("alice", "ETH", "5");
            faucet("bob", "USDT", "20000");

            ResponseEntity<String> maker = restTemplate.postForEntity("/api/v1/exchange/orders",
                    order("alice", "SELL", "2000", "1"), String.class);
            assertThat(maker.getStatusCode().value()).isEqualTo(200);

            JsonNode bookAfterMaker = awaitType(listener, "orderbook");
            assertThat(bookAfterMaker.at("/data/asks")).hasSize(1);
            assertThat(bookAfterMaker.at("/data/asks/0/price").decimalValue()).isEqualByComparingTo("2000");
            assertThat(bookAfterMaker.at("/data/lastPrice").isMissingNode()).isTrue();

            ResponseEntity<String> taker = restTemplate.postForEntity("/api/v1/exchange/orders",
                    order("bob", "BUY", "2000", "1"), String.class);
            assertThat(taker.getStatusCode().value()).isEqualTo(200);

            JsonNode trade = awaitType(listener, "trade");
            assertThat(trade.at("/data/price").decimalValue()).isEqualByComparingTo("2000");
            assertThat(trade.at("/data/quantity").decimalValue()).isEqualByComparingTo("1");
            assertThat(trade.at("/data/takerSide").asText()).isEqualTo("BUY");

            JsonNode bookAfterTrade = awaitType(listener, "orderbook");
            assertThat(bookAfterTrade.at("/data/asks")).isEmpty();
            assertThat(bookAfterTrade.at("/data/lastPrice").decimalValue()).isEqualByComparingTo("2000");

            // Unsupported symbols and ops produce structured errors without closing the socket.
            webSocket.sendText("{\"op\":\"subscribe\",\"symbol\":\"NOPE-USDT\"}", true);
            JsonNode error = awaitType(listener, "error");
            assertThat(error.get("message").asText()).contains("NOPE-USDT");

            webSocket.sendText("{\"op\":\"ping\"}", true);
            assertThat(awaitType(listener, "pong")).isNotNull();
        } finally {
            webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(5, TimeUnit.SECONDS);
        }
    }

    private void faucet(String userId, String asset, String amount) {
        Map<String, Object> body = Map.of("userId", userId, "asset", asset, "amount", new BigDecimal(amount));
        ResponseEntity<String> response = restTemplate.postForEntity("/api/v1/exchange/faucet", body, String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
    }

    private Map<String, Object> order(String userId, String side, String price, String quantity) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("userId", userId);
        body.put("symbol", "ETH-USDT");
        body.put("side", side);
        body.put("type", "LIMIT");
        body.put("timeInForce", "GTC");
        body.put("price", new BigDecimal(price));
        body.put("quantity", new BigDecimal(quantity));
        return body;
    }

    private JsonNode awaitType(CollectingListener listener, String type) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            String raw = listener.messages.poll(200, TimeUnit.MILLISECONDS);
            if (raw == null) {
                continue;
            }
            JsonNode node = objectMapper.readTree(raw);
            if (type.equals(node.path("type").asText())) {
                return node;
            }
        }
        throw new AssertionError("Timed out waiting for WebSocket message of type '" + type + "'");
    }

    private static final class CollectingListener implements WebSocket.Listener {
        private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        private final StringBuilder buffer = new StringBuilder();

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                messages.add(buffer.toString());
                buffer.setLength(0);
            }
            webSocket.request(1);
            return null;
        }
    }
}
