package io.web3forge.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import org.junit.jupiter.api.Test;
import org.web3j.utils.Numeric;

class Erc20CodecTest {

    private static final String TOKEN = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48";
    private static final String OWNER = "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266";

    @Test
    void encodesStandardFunctionSelectors() {
        String balanceOf = Erc20Codec.encodeBalanceOf(OWNER);
        assertThat(balanceOf).startsWith("0x70a08231").hasSize(10 + 64);
        assertThat(balanceOf.substring(10)).endsWith(OWNER.substring(2).toLowerCase());

        String transfer = Erc20Codec.encodeTransfer(TOKEN, BigInteger.valueOf(1_000_000));
        assertThat(transfer).startsWith("0xa9059cbb").hasSize(10 + 128);
        assertThat(transfer.substring(10, 74)).startsWith("000000000000000000000000").endsWith(TOKEN.substring(2).toLowerCase());
        assertThat(transfer.substring(74)).isEqualTo(Numeric.toHexStringNoPrefixZeroPadded(BigInteger.valueOf(1_000_000), 64));

        assertThat(Erc20Codec.encodeApprove(TOKEN, BigInteger.TEN)).startsWith("0x095ea7b3");
        assertThat(Erc20Codec.encodeTransferFrom(OWNER, TOKEN, BigInteger.TEN)).startsWith("0x23b872dd");
        assertThat(Erc20Codec.encodeAllowance(OWNER, TOKEN)).startsWith("0xdd62ed3e");
        assertThat(Erc20Codec.encodeDecimals()).startsWith("0x313ce567");
        assertThat(Erc20Codec.encodeSymbol()).startsWith("0x95d89b41");
        assertThat(Erc20Codec.encodeTotalSupply()).startsWith("0x18160ddd");
    }

    @Test
    void decodesUint256AndAddress() {
        BigInteger amount = new BigInteger("123456789012345678901234567890");
        String uintReturn = "0x" + Numeric.toHexStringNoPrefixZeroPadded(amount, 64);
        assertThat(Erc20Codec.decodeUint256(uintReturn)).isEqualTo(amount);

        String addressReturn = "0x" + "0".repeat(24) + TOKEN.substring(2).toLowerCase();
        assertThat(Erc20Codec.decodeAddress(addressReturn)).isEqualTo(TOKEN);
    }

    @Test
    void decodesAbiEncodedString() {
        // offset 32, length 4, "USDT" padded to 32 bytes
        String encoded = "0x"
                + Numeric.toHexStringNoPrefixZeroPadded(BigInteger.valueOf(32), 64)
                + Numeric.toHexStringNoPrefixZeroPadded(BigInteger.valueOf(4), 64)
                + "5553445400000000000000000000000000000000000000000000000000000000";
        assertThat(Erc20Codec.decodeString(encoded)).isEqualTo("USDT");
    }

    @Test
    void rejectsBadInput() {
        assertThatThrownBy(() -> Erc20Codec.decodeUint256("0x")).isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> Erc20Codec.decodeUint256("0x1234")).isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> Erc20Codec.encodeTransfer("0xbad", BigInteger.ONE)).isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> Erc20Codec.encodeTransfer(TOKEN, BigInteger.valueOf(-1))).isInstanceOf(WalletException.class);
    }
}
