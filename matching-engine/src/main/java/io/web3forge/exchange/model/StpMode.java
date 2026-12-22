package io.web3forge.exchange.model;

/** Self-trade prevention mode applied to an incoming (taker) order. */
public enum StpMode {
    /** Self-trades are allowed. */
    NONE,
    /** If the taker would match its own resting order, the taker is cancelled instead. */
    CANCEL_TAKER
}
