package io.web3forge.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.BigInteger;
import org.junit.jupiter.api.Test;

class UnitConverterTest {

    @Test
    void convertsEtherAndWei() {
        assertThat(UnitConverter.ethToWei("1")).isEqualTo(new BigInteger("1000000000000000000"));
        assertThat(UnitConverter.ethToWei(new BigDecimal("0.000000000000000001"))).isEqualTo(BigInteger.ONE);
        assertThat(UnitConverter.ethToWei("1.5")).isEqualTo(new BigInteger("1500000000000000000"));
        assertThat(UnitConverter.weiToEth(new BigInteger("1500000000000000000"))).isEqualByComparingTo("1.5");
        assertThat(UnitConverter.weiToEth(BigInteger.ONE)).isEqualByComparingTo("0.000000000000000001");
        assertThat(UnitConverter.weiToEth(BigInteger.ZERO)).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void convertsGweiAndGenericUnits() {
        assertThat(UnitConverter.gweiToWei(1)).isEqualTo(new BigInteger("1000000000"));
        assertThat(UnitConverter.gweiToWei(new BigDecimal("2.5"))).isEqualTo(new BigInteger("2500000000"));
        assertThat(UnitConverter.weiToGwei(new BigInteger("2500000000"))).isEqualByComparingTo("2.5");
        assertThat(UnitConverter.toUnits(new BigDecimal("1.5"), 6)).isEqualTo(new BigInteger("1500000"));
        assertThat(UnitConverter.formatUnits(new BigInteger("1500000"), 6)).isEqualTo("1.5");
        assertThat(UnitConverter.formatUnits(BigInteger.ZERO, 18)).isEqualTo("0");
    }

    @Test
    void rejectsInvalidAmounts() {
        assertThatThrownBy(() -> UnitConverter.ethToWei("-1")).isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> UnitConverter.ethToWei("0.0000000000000000001")).isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> UnitConverter.toUnits(new BigDecimal("1.1234567"), 6)).isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> UnitConverter.ethToWei("abc")).isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> UnitConverter.toUnits(BigDecimal.ONE, -1)).isInstanceOf(WalletException.class);
    }
}
