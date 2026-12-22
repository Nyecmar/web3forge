package io.web3forge.exchange.model;

/** Time-in-force policies. Market orders always behave as {@link #IOC}. */
public enum TimeInForce {
    /** Good-till-cancelled: unfilled remainder rests in the book. */
    GTC,
    /** Immediate-or-cancel: fill what you can, cancel the rest. */
    IOC,
    /** Fill-or-kill: execute the full quantity immediately or cancel the whole order. */
    FOK,
    /** Post-only: only allowed to rest as a maker; rejected if it would cross the spread. */
    POST_ONLY
}
