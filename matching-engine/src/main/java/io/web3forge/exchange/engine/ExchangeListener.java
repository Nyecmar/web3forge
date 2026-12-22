package io.web3forge.exchange.engine;

import io.web3forge.exchange.model.OrderBookSnapshot;
import io.web3forge.exchange.model.OrderView;
import io.web3forge.exchange.model.Trade;

/**
 * Callbacks fired by the matching engine after book mutations. Implementations must be fast and
 * non-blocking because callbacks run while the order book monitor is held.
 */
public interface ExchangeListener {

    default void onTrade(Trade trade) {
    }

    default void onOrderUpdate(OrderView order) {
    }

    default void onBookUpdate(OrderBookSnapshot snapshot) {
    }
}
