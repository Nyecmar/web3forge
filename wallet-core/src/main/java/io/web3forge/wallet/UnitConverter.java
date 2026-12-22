package io.web3forge.wallet;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Objects;

/**
 * Exact conversions between human readable token amounts and on-chain integer units.
 * All conversions use {@link BigDecimal} / {@link BigInteger}; floating point is never used.
 */
public final class UnitConverter {

    public static final int WEI_DECIMALS = 18;
    public static final int GWEI_DECIMALS = 9;

    private UnitConverter() {
    }

    public static BigInteger ethToWei(BigDecimal ether) {
        return toUnits(ether, WEI_DECIMALS);
    }

    public static BigInteger ethToWei(String ether) {
        return ethToWei(parseDecimal(ether, "ether amount"));
    }

    public static BigDecimal weiToEth(BigInteger wei) {
        return fromUnits(wei, WEI_DECIMALS);
    }

    public static BigInteger gweiToWei(BigDecimal gwei) {
        return toUnits(gwei, GWEI_DECIMALS);
    }

    public static BigInteger gweiToWei(long gwei) {
        return BigInteger.valueOf(gwei).multiply(BigInteger.TEN.pow(GWEI_DECIMALS));
    }

    public static BigDecimal weiToGwei(BigInteger wei) {
        return fromUnits(wei, GWEI_DECIMALS);
    }

    /**
     * Converts a human readable amount into the smallest unit for the given decimals.
     *
     * @throws WalletException if the amount is negative or has more fractional digits than supported
     */
    public static BigInteger toUnits(BigDecimal amount, int decimals) {
        Objects.requireNonNull(amount, "amount");
        if (decimals < 0) {
            throw new WalletException("Decimals must not be negative");
        }
        if (amount.signum() < 0) {
            throw new WalletException("Amount must not be negative");
        }
        BigDecimal normalized = amount.stripTrailingZeros();
        if (normalized.scale() > decimals) {
            throw new WalletException("Amount has more than " + decimals + " decimal places: " + amount.toPlainString());
        }
        return normalized.movePointRight(decimals).toBigIntegerExact();
    }

    /**
     * Converts an integer on-chain amount into a human readable decimal with trailing zeros removed.
     */
    public static BigDecimal fromUnits(BigInteger raw, int decimals) {
        Objects.requireNonNull(raw, "raw");
        if (decimals < 0) {
            throw new WalletException("Decimals must not be negative");
        }
        if (raw.signum() == 0) {
            return BigDecimal.ZERO;
        }
        return new BigDecimal(raw).movePointLeft(decimals).stripTrailingZeros();
    }

    /**
     * Formats an on-chain amount as a plain decimal string (no scientific notation).
     */
    public static String formatUnits(BigInteger raw, int decimals) {
        return fromUnits(raw, decimals).toPlainString();
    }

    public static BigDecimal parseDecimal(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new WalletException(field + " is required");
        }
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            throw new WalletException("Invalid decimal for " + field + ": " + value);
        }
    }
}
