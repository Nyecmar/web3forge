package io.web3forge.wallet;

/**
 * Unchecked exception thrown by the wallet toolkit for invalid input, signing failures,
 * keystore errors and JSON-RPC errors.
 */
public class WalletException extends RuntimeException {

    public WalletException(String message) {
        super(message);
    }

    public WalletException(String message, Throwable cause) {
        super(message, cause);
    }
}
