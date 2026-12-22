package io.web3forge.server.ws;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.web3forge.exchange.engine.ExchangeListener;
import io.web3forge.exchange.model.OrderBookSnapshot;
import io.web3forge.exchange.model.Trade;
import io.web3forge.exchange.service.ExchangeService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * Real-time market data WebSocket endpoint ({@code /ws/exchange}).
 *
 * <p>Protocol (JSON text frames):</p>
 * <pre>
 * client -&gt; server : {"op":"subscribe","symbol":"ETH-USDT"}
 *                    {"op":"unsubscribe"}
 *                    {"op":"ping"}
 * server -&gt; client : {"type":"snapshot","symbol":"ETH-USDT","orderbook":{...},"trades":[...]}
 *                    {"type":"orderbook","data":{...}}
 *                    {"type":"trade","data":{...}}
 *                    {"type":"pong"}
 *                    {"type":"error","message":"..."}
 * </pre>
 *
 * <p>Engine callbacks run while the order book monitor is held, so they only enqueue work on a
 * single-threaded bounded executor that performs the actual socket writes.</p>
 */
@Component
public class ExchangeWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(ExchangeWebSocketHandler.class);
    private static final int SNAPSHOT_TRADES = 50;

    private final ExchangeService exchange;
    private final ObjectMapper objectMapper;
    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();
    /** session id -> subscribed symbol. */
    private final Map<String, String> subscriptions = new ConcurrentHashMap<>();
    private final ThreadPoolExecutor broadcaster = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(10_000),
            runnable -> {
                Thread thread = new Thread(runnable, "ws-broadcast");
                thread.setDaemon(true);
                return thread;
            },
            new ThreadPoolExecutor.DiscardOldestPolicy());

    private final ExchangeListener listener = new ExchangeListener() {
        @Override
        public void onTrade(Trade trade) {
            broadcaster.execute(() -> broadcastTrade(trade));
        }

        @Override
        public void onBookUpdate(OrderBookSnapshot snapshot) {
            broadcaster.execute(() -> broadcastBook(snapshot));
        }
    };

    public ExchangeWebSocketHandler(ExchangeService exchange, ObjectMapper objectMapper) {
        this.exchange = exchange;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    void registerListener() {
        exchange.addListener(listener);
    }

    @PreDestroy
    void shutdown() {
        exchange.removeListener(listener);
        broadcaster.shutdownNow();
        for (WebSocketSession session : sessions.values()) {
            try {
                session.close(CloseStatus.GOING_AWAY);
            } catch (IOException ignored) {
                // best effort on shutdown
            }
        }
        sessions.clear();
        subscriptions.clear();
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        sessions.put(session.getId(), session);
        Map<String, Object> welcome = new LinkedHashMap<>();
        welcome.put("type", "welcome");
        welcome.put("message", "Send {\"op\":\"subscribe\",\"symbol\":\"ETH-USDT\"} to receive market data");
        welcome.put("symbols", exchange.symbols());
        send(session, welcome);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        JsonNode root;
        try {
            root = objectMapper.readTree(message.getPayload());
        } catch (IOException e) {
            send(session, Map.of("type", "error", "message", "Invalid JSON"));
            return;
        }
        String op = root.path("op").asText("");
        switch (op) {
            case "subscribe" -> subscribe(session, root.path("symbol").asText(""));
            case "unsubscribe" -> {
                subscriptions.remove(session.getId());
                send(session, Map.of("type", "unsubscribed"));
            }
            case "ping" -> send(session, Map.of("type", "pong"));
            default -> send(session, Map.of("type", "error", "message", "Unsupported op: " + op));
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session.getId());
        subscriptions.remove(session.getId());
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.debug("WebSocket transport error on session {}: {}", session.getId(), exception.getMessage());
        sessions.remove(session.getId());
        subscriptions.remove(session.getId());
    }

    private void subscribe(WebSocketSession session, String rawSymbol) {
        String symbol = rawSymbol == null ? "" : rawSymbol.trim().toUpperCase(Locale.ROOT);
        if (symbol.isEmpty() || exchange.market(symbol) == null) {
            send(session, Map.of("type", "error", "message", "Unknown symbol: " + rawSymbol + ". Available: " + exchange.symbols()));
            return;
        }
        subscriptions.put(session.getId(), symbol);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "snapshot");
        payload.put("symbol", symbol);
        payload.put("orderbook", exchange.getOrderBook(symbol, 20));
        payload.put("trades", exchange.getTrades(symbol, SNAPSHOT_TRADES));
        payload.put("makerFeeRate", exchange.makerFeeRate());
        payload.put("takerFeeRate", exchange.takerFeeRate());
        send(session, payload);
    }

    private void broadcastBook(OrderBookSnapshot snapshot) {
        String json = toJson(Map.of("type", "orderbook", "data", snapshot));
        if (json == null) {
            return;
        }
        sendToSubscribers(snapshot.symbol(), json);
    }

    private void broadcastTrade(Trade trade) {
        String json = toJson(Map.of("type", "trade", "data", trade));
        if (json == null) {
            return;
        }
        sendToSubscribers(trade.symbol(), json);
    }

    private void sendToSubscribers(String symbol, String json) {
        TextMessage message = new TextMessage(json);
        for (Map.Entry<String, String> entry : subscriptions.entrySet()) {
            if (!symbol.equals(entry.getValue())) {
                continue;
            }
            WebSocketSession session = sessions.get(entry.getKey());
            if (session == null) {
                continue;
            }
            synchronized (session) {
                try {
                    if (session.isOpen()) {
                        session.sendMessage(message);
                    }
                } catch (IOException | RuntimeException e) {
                    log.debug("Dropping WebSocket session {}: {}", session.getId(), e.getMessage());
                    sessions.remove(session.getId());
                    subscriptions.remove(session.getId());
                }
            }
        }
    }

    private void send(WebSocketSession session, Object payload) {
        String json = toJson(payload);
        if (json == null) {
            return;
        }
        synchronized (session) {
            try {
                if (session.isOpen()) {
                    session.sendMessage(new TextMessage(json));
                }
            } catch (IOException | RuntimeException e) {
                log.debug("Failed to send WebSocket message to {}: {}", session.getId(), e.getMessage());
            }
        }
    }

    private String toJson(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (IOException e) {
            log.warn("Failed to serialise WebSocket payload: {}", e.getMessage());
            return null;
        }
    }

    /** Visible for tests. */
    List<String> subscribedSymbols() {
        return subscriptions.values().stream().distinct().toList();
    }
}
