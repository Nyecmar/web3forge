package io.web3forge.wallet;

import java.math.BigInteger;

/**
 * A locally signed transaction ready to be broadcast with {@code eth_sendRawTransaction}.
 *
 * @param rawTransaction 0x-prefixed RLP encoded signed transaction
 * @param txHash         keccak256 hash of the signed transaction
 * @param from           checksummed sender address
 * @param to             recipient or contract address
 * @param type           {@code legacy} (EIP-155) or {@code eip1559}
 * @param chainId        target chain id
 * @param nonce          sender nonce used for the signature
 */
public record SignedTransaction(
        String rawTransaction,
        String txHash,
        String from,
        String to,
        String type,
        long chainId,
        BigInteger nonce) {

    @Override
    public String toString() {
        return "SignedTransaction[type=" + type + ", txHash=" + txHash + ", from=" + from + ", to=" + to + "]";
    }
}
