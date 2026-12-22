package io.web3forge.exchange.model;

/**
 * Domain exception carrying a stable machine-readable error code.
 */
public class ExchangeException extends RuntimeException {

    public static final String INVALID_ORDER = "INVALID_ORDER";
    public static final String INVALID_AMOUNT = "INVALID_AMOUNT";
    public static final String UNKNOWN_SYMBOL = "UNKNOWN_SYMBOL";
    public static final String INSUFFICIENT_BALANCE = "INSUFFICIENT_BALANCE";
    public static final String ORDER_NOT_FOUND = "ORDER_NOT_FOUND";
    public static final String ORDER_NOT_OWNED = "ORDER_NOT_OWNED";
    public static final String ORDER_NOT_OPEN = "ORDER_NOT_OPEN";
    public static final String INVALID_MODIFY = "INVALID_MODIFY";

    private final String code;

    public ExchangeException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
