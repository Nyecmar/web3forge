package io.web3forge.wallet;

import java.math.BigInteger;
import java.util.Locale;
import org.web3j.crypto.Credentials;
import org.web3j.crypto.Hash;
import org.web3j.crypto.RawTransaction;
import org.web3j.crypto.TransactionEncoder;
import org.web3j.utils.Numeric;

/**
 * Local transaction signing for legacy EIP-155 and EIP-1559 (type 2) transactions.
 * No private key ever leaves this process.
 */
public final class TransactionSigner {

    public static final String TYPE_LEGACY = "legacy";
    public static final String TYPE_EIP1559 = "eip1559";

    private TransactionSigner() {
    }

    /**
     * Signs a legacy transaction with EIP-155 replay protection.
     *
     * @param valueWei amount in wei (null is treated as zero)
     * @param data     hex encoded calldata (null or blank is treated as "0x")
     */
    public static SignedTransaction signLegacy(
            String privateKey,
            long chainId,
            BigInteger nonce,
            BigInteger gasPrice,
            BigInteger gasLimit,
            String to,
            BigInteger valueWei,
            String data) {
        validateCommon(chainId, nonce, gasLimit, to);
        requirePositive(gasPrice, "gasPrice");
        BigInteger value = valueWei == null ? BigInteger.ZERO : valueWei;
        requireNonNegative(value, "valueWei");
        String calldata = normalizeData(data);

        Credentials credentials = credentials(privateKey);
        RawTransaction rawTx = RawTransaction.createTransaction(nonce, gasPrice, gasLimit, to, value, calldata);
        byte[] signed = TransactionEncoder.signMessage(rawTx, chainId, credentials);
        return new SignedTransaction(
                Numeric.toHexString(signed),
                hashOf(signed),
                WalletService.toChecksumAddress(credentials.getAddress()),
                to,
                TYPE_LEGACY,
                chainId,
                nonce);
    }

    /**
     * Signs an EIP-1559 dynamic fee transaction.
     *
     * @param maxPriorityFeePerGas tip paid to the block producer, in wei
     * @param maxFeePerGas         maximum total fee per gas, in wei
     */
    public static SignedTransaction signEip1559(
            String privateKey,
            long chainId,
            BigInteger nonce,
            BigInteger maxPriorityFeePerGas,
            BigInteger maxFeePerGas,
            BigInteger gasLimit,
            String to,
            BigInteger valueWei,
            String data) {
        validateCommon(chainId, nonce, gasLimit, to);
        requireNonNegative(maxPriorityFeePerGas, "maxPriorityFeePerGas");
        requirePositive(maxFeePerGas, "maxFeePerGas");
        if (maxFeePerGas.compareTo(maxPriorityFeePerGas) < 0) {
            throw new WalletException("maxFeePerGas must be greater than or equal to maxPriorityFeePerGas");
        }
        BigInteger value = valueWei == null ? BigInteger.ZERO : valueWei;
        requireNonNegative(value, "valueWei");
        String calldata = normalizeData(data);

        Credentials credentials = credentials(privateKey);
        RawTransaction rawTx = RawTransaction.createTransaction(
                chainId, nonce, gasLimit, to, value, calldata, maxPriorityFeePerGas, maxFeePerGas);
        byte[] signed = TransactionEncoder.signMessage(rawTx, credentials);
        return new SignedTransaction(
                Numeric.toHexString(signed),
                hashOf(signed),
                WalletService.toChecksumAddress(credentials.getAddress()),
                to,
                TYPE_EIP1559,
                chainId,
                nonce);
    }

    /**
     * Normalises hex calldata to a 0x-prefixed lowercase string; empty data becomes "0x".
     */
    public static String normalizeData(String data) {
        if (data == null || data.isBlank()) {
            return "0x";
        }
        String trimmed = data.trim();
        String hex = trimmed.startsWith("0x") || trimmed.startsWith("0X")
                ? trimmed.substring(2).toLowerCase(Locale.ROOT)
                : trimmed.toLowerCase(Locale.ROOT);
        if (hex.isEmpty()) {
            return "0x";
        }
        if (!hex.matches("^[0-9a-f]+$") || hex.length() % 2 != 0) {
            throw new WalletException("Transaction data must be an even-length hex string");
        }
        return "0x" + hex;
    }

    private static Credentials credentials(String privateKey) {
        return Credentials.create(WalletService.keyPairFromPrivateKey(privateKey));
    }

    private static void validateCommon(long chainId, BigInteger nonce, BigInteger gasLimit, String to) {
        if (chainId <= 0) {
            throw new WalletException("chainId must be positive");
        }
        requireNonNegative(nonce, "nonce");
        requirePositive(gasLimit, "gasLimit");
        WalletService.normalizeAddress(to);
    }

    private static void requirePositive(BigInteger value, String field) {
        if (value == null || value.signum() <= 0) {
            throw new WalletException(field + " must be greater than zero");
        }
    }

    private static void requireNonNegative(BigInteger value, String field) {
        if (value == null || value.signum() < 0) {
            throw new WalletException(field + " must not be null or negative");
        }
    }

    private static String hashOf(byte[] signedTransaction) {
        return Numeric.toHexString(Hash.sha3(signedTransaction));
    }
}
