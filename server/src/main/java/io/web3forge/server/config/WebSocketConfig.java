package io.web3forge.server.config;

import io.web3forge.server.ws.ExchangeWebSocketHandler;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * Registers the raw WebSocket endpoint used for real-time order book and trade updates.
 */
@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final ExchangeWebSocketHandler exchangeWebSocketHandler;

    public WebSocketConfig(ExchangeWebSocketHandler exchangeWebSocketHandler) {
        this.exchangeWebSocketHandler = exchangeWebSocketHandler;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(exchangeWebSocketHandler, "/ws/exchange")
                .setAllowedOriginPatterns("*");
    }
}
