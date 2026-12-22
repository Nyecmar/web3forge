package io.web3forge.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import org.junit.jupiter.api.Test;
import org.web3j.crypto.Hash;
import org.web3j.crypto.RawTransaction;
import org.web3j.crypto.TransactionDecoder;
import org.web3j.crypto.transaction.type.Transaction1559;
import org.web3j.crypto.transaction.type.TransactionType;
import org.web3j.utils.Numeric;

class TransactionSignerTest {

    private static final String KEY = "0xac0974bec39a17e36ba4a6b4d238ff944bacb478cbed5efcae784d7bf4f2ff80";
    private static final String FROM = "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266";
    private static final String TO = "0x70997970C51812dc3A010C7d01b50e0d17dc79C8";

    @Test
    void signsEip1559Transaction() {
        BigInteger value = UnitConverter.ethToWei("0.01");
        SignedTransaction signed = TransactionSigner.signEip1559(
                KEY, 1L, BigInteger.valueOf(7), BigInteger.valueOf(1_000_000_000L),
                BigInteger.valueOf(20_000_000_000L), BigInteger.valueOf(21_000L),
                TO, value, null);

        assertThat(signed.type()).isEqualTo("eip1559");
        assertThat(signed.from()).isEqualTo(FROM);
        assertThat(signed.to()).isEqualTo(TO);
        assertThat(signed.chainId()).isEqualTo(1L);
        assertThat(signed.rawTransaction()).startsWith("0x02");
        assertThat(signed.txHash()).isEqualTo(Numeric.toHexString(Hash.sha3(Numeric.hexStringToByteArray(signed.rawTransaction()))));

        RawTransaction decoded = TransactionDecoder.decode(signed.rawTransaction());
        assertThat(decoded.getType()).isEqualTo(TransactionType.EIP1559);
        assertThat(decoded.getNonce()).isEqualTo(BigInteger.valueOf(7));
        assertThat(decoded.getGasLimit()).isEqualTo(BigInteger.valueOf(21_000L));
        assertThat(decoded.getTo()).isEqualToIgnoringCase(TO);
        assertThat(decoded.getValue()).isEqualTo(value);
        assertThat(((Transaction1559) decoded.getTransaction()).getChainId()).isEqualTo(1L);
        assertThat(decoded.getData()).isIn("", "0x");
    }

    @Test
    void signsLegacyTransactionWithReplayProtection() {
        SignedTransaction mainnet = TransactionSigner.signLegacy(
                KEY, 1L, BigInteger.ZERO, BigInteger.valueOf(10_000_000_000L), BigInteger.valueOf(21_000L),
                TO, BigInteger.TEN, "0x");
        SignedTransaction polygon = TransactionSigner.signLegacy(
                KEY, 137L, BigInteger.ZERO, BigInteger.valueOf(10_000_000_000L), BigInteger.valueOf(21_000L),
                TO, BigInteger.TEN, "0x");

        assertThat(mainnet.type()).isEqualTo("legacy");
        assertThat(mainnet.from()).isEqualTo(FROM);
        assertThat(mainnet.rawTransaction()).startsWith("0xf8").doesNotStartWith("0x02");
        // EIP-155 binds the signature to the chain id, so different chains produce different payloads.
        assertThat(mainnet.rawTransaction()).isNotEqualTo(polygon.rawTransaction());
        assertThat(mainnet.txHash()).isNotEqualTo(polygon.txHash());

        RawTransaction decoded = TransactionDecoder.decode(mainnet.rawTransaction());
        assertThat(decoded.getType()).isEqualTo(TransactionType.LEGACY);
        assertThat(decoded.getNonce()).isZero();
        assertThat(decoded.getTo()).isEqualToIgnoringCase(TO);
        assertThat(decoded.getValue()).isEqualTo(BigInteger.TEN);
    }

    @Test
    void signingIsDeterministicForSameInputs() {
        SignedTransaction a = TransactionSigner.signEip1559(
                KEY, 1L, BigInteger.ONE, BigInteger.ONE, BigInteger.TEN, BigInteger.valueOf(21_000L), TO, BigInteger.ZERO, "0x");
        SignedTransaction b = TransactionSigner.signEip1559(
                KEY, 1L, BigInteger.ONE, BigInteger.ONE, BigInteger.TEN, BigInteger.valueOf(21_000L), TO, BigInteger.ZERO, "0x");
        assertThat(a.rawTransaction()).isEqualTo(b.rawTransaction());
        assertThat(a.txHash()).isEqualTo(b.txHash());
    }

    @Test
    void normalisesCalldata() {
        assertThat(TransactionSigner.normalizeData(null)).isEqualTo("0x");
        assertThat(TransactionSigner.normalizeData("0XABCD")).isEqualTo("0xabcd");
        assertThatThrownBy(() -> TransactionSigner.normalizeData("0xabc")).isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> TransactionSigner.normalizeData("0xzz")).isInstanceOf(WalletException.class);
    }

    @Test
    void validatesInputs() {
        BigInteger gas = BigInteger.valueOf(21_000L);
        assertThatThrownBy(() -> TransactionSigner.signEip1559(KEY, 0L, BigInteger.ZERO, BigInteger.ONE, BigInteger.TEN, gas, TO, BigInteger.ZERO, "0x"))
                .isInstanceOf(WalletException.class).hasMessageContaining("chainId");
        assertThatThrownBy(() -> TransactionSigner.signEip1559(KEY, 1L, BigInteger.ZERO, BigInteger.TEN, BigInteger.ONE, gas, TO, BigInteger.ZERO, "0x"))
                .isInstanceOf(WalletException.class).hasMessageContaining("maxFeePerGas");
        assertThatThrownBy(() -> TransactionSigner.signEip1559(KEY, 1L, BigInteger.valueOf(-1), BigInteger.ONE, BigInteger.TEN, gas, TO, BigInteger.ZERO, "0x"))
                .isInstanceOf(WalletException.class).hasMessageContaining("nonce");
        assertThatThrownBy(() -> TransactionSigner.signEip1559(KEY, 1L, BigInteger.ZERO, BigInteger.ONE, BigInteger.TEN, gas, "0xnot-an-address", BigInteger.ZERO, "0x"))
                .isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> TransactionSigner.signEip1559(KEY, 1L, BigInteger.ZERO, BigInteger.ONE, BigInteger.TEN, BigInteger.ZERO, TO, BigInteger.ZERO, "0x"))
                .isInstanceOf(WalletException.class).hasMessageContaining("gasLimit");
        assertThatThrownBy(() -> TransactionSigner.signLegacy("0xbad", 1L, BigInteger.ZERO, BigInteger.ONE, gas, TO, BigInteger.ZERO, "0x"))
                .isInstanceOf(WalletException.class);
    }
}
