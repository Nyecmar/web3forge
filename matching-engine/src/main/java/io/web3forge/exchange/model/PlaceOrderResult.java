package io.web3forge.exchange.model;

import java.util.List;

/**
 * Result of submitting an order: the final state of the taker order and every trade it generated.
 */
public record PlaceOrderResult(OrderView order, List<Trade> trades) {
}
