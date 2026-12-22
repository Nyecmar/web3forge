package io.web3forge.exchange.model;

/** Lifecycle state of an order. */
public enum OrderStatus {
    /** Accepted and resting in the book without any fill. */
    NEW,
    /** Resting in the book with at least one fill. */
    PARTIALLY_FILLED,
    /** Fully executed. */
    FILLED,
    /** Cancelled by the user, or cancelled by self-trade prevention. */
    CANCELED,
    /** Remainder cancelled by time-in-force (IOC / FOK / MARKET). */
    EXPIRED,
    /** Rejected before touching the book (for example a marketable post-only order). */
    REJECTED;

    public boolean isOpen() {
        return this == NEW || this == PARTIALLY_FILLED;
    }

    public boolean isTerminal() {
        return !isOpen();
    }
}
