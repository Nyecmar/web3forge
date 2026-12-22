package io.web3forge.exchange.model;

/** Order execution type. */
public enum OrderType {
    /** Executes at the best available price or rests in the book at its limit price. */
    LIMIT,
    /** Executes immediately against resting orders; any unfilled remainder is cancelled. */
    MARKET
}
