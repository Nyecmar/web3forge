package io.web3forge.exchange.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Decimal helpers for the exchange. Prices, quantities and quote amounts are exact
 * {@link BigDecimal} values with at most 8 fractional digits.
 */
public final class Amounts {

    /** Maximum supported decimal places for prices, quantities and amounts. */
    public static final int SCALE = 8;
    /** Smallest representable amount unit (10^-8). */
    public static final BigDecimal UNIT = new BigDecimal("0.00000001");

    private Amounts() {
    }

    /**
     * Validates that a value is strictly positive and has at most {@code maxScale} decimals.
     *
     * @return the value with trailing zeros stripped
     */
    public static BigDecimal positive(BigDecimal value, String field, int maxScale) {
        if (value == null) {
            throw new ExchangeException(ExchangeException.INVALID_ORDER, field + " is required");
        }
        if (value.signum() <= 0) {
            throw new ExchangeException(ExchangeException.INVALID_ORDER, field + " must be greater than zero");
        }
        if (scaleOf(value) > maxScale) {
            throw new ExchangeException(ExchangeException.INVALID_ORDER,
                    field + " supports at most " + maxScale + " decimal places");
        }
        return value;
    }

    public static int scaleOf(BigDecimal value) {
        return Math.max(0, value.stripTrailingZeros().scale());
    }

    /**
     * Quote value of a fill: {@code price * quantity} rounded half-up to 8 decimals.
     */
    public static BigDecimal quote(BigDecimal price, BigDecimal quantity) {
        return price.multiply(quantity).setScale(SCALE, RoundingMode.HALF_UP);
    }

    /**
     * Rounds half-up to 8 decimals and strips trailing zeros.
     */
    public static BigDecimal round8(BigDecimal value) {
        return value.setScale(SCALE, RoundingMode.HALF_UP).stripTrailingZeros();
    }

    /**
     * Rounds up (towards positive infinity) to 8 decimals and strips trailing zeros.
     * Used when freezing funds so that the frozen amount always covers the final debit.
     */
    public static BigDecimal ceil8(BigDecimal value) {
        return value.setScale(SCALE, RoundingMode.CEILING).stripTrailingZeros();
    }

    /**
     * Adds two amounts without introducing rounding.
     */
    public static BigDecimal add(BigDecimal a, BigDecimal b) {
        BigDecimal result = (a == null ? BigDecimal.ZERO : a).add(b == null ? BigDecimal.ZERO : b);
        return result.signum() == 0 ? BigDecimal.ZERO : result;
    }
}
