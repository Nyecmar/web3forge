package io.web3forge.exchange.service;

import io.web3forge.exchange.model.ExchangeException;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

/**
 * In-memory exchange account with available and frozen buckets per asset.
 * Not thread-safe: all access is serialised by {@link ExchangeService}'s lock.
 */
final class Account {

    private final String userId;
    private final Map<String, BigDecimal> available = new HashMap<>();
    private final Map<String, BigDecimal> frozen = new HashMap<>();

    Account(String userId) {
        this.userId = userId;
    }

    String userId() {
        return userId;
    }

    BigDecimal available(String asset) {
        return available.getOrDefault(asset, BigDecimal.ZERO);
    }

    BigDecimal frozen(String asset) {
        return frozen.getOrDefault(asset, BigDecimal.ZERO);
    }

    /**
     * Union of every asset this account currently holds in either bucket.
     */
    java.util.Set<String> assets() {
        java.util.Set<String> assets = new java.util.HashSet<>(available.keySet());
        assets.addAll(frozen.keySet());
        return assets;
    }

    void creditAvailable(String asset, BigDecimal amount) {
        add(available, asset, amount);
    }

    void debitAvailable(String asset, BigDecimal amount) {
        BigDecimal current = available(asset);
        if (current.compareTo(amount) < 0) {
            throw new ExchangeException(ExchangeException.INSUFFICIENT_BALANCE,
                    "Insufficient " + asset + " balance: available " + current.toPlainString()
                            + ", required " + amount.toPlainString());
        }
        add(available, asset, amount.negate());
    }

    /**
     * Moves funds from available to frozen.
     */
    void freeze(String asset, BigDecimal amount) {
        debitAvailable(asset, amount);
        add(frozen, asset, amount);
    }

    void debitFrozen(String asset, BigDecimal amount) {
        BigDecimal current = frozen(asset);
        if (current.compareTo(amount) < 0) {
            throw new IllegalStateException("Frozen " + asset + " underflow for user " + userId
                    + ": frozen " + current.toPlainString() + ", required " + amount.toPlainString());
        }
        add(frozen, asset, amount.negate());
    }

    /**
     * Releases frozen funds back to available.
     */
    void releaseFrozen(String asset, BigDecimal amount) {
        debitFrozen(asset, amount);
        creditAvailable(asset, amount);
    }

    private static void add(Map<String, BigDecimal> balances, String asset, BigDecimal delta) {
        if (delta.signum() == 0) {
            return;
        }
        BigDecimal next = balances.getOrDefault(asset, BigDecimal.ZERO).add(delta);
        if (next.signum() == 0) {
            balances.remove(asset);
        } else {
            balances.put(asset, next);
        }
    }
}
