package io.web3forge.wallet;

import java.math.BigInteger;

/**
 * Flattened transaction receipt returned by {@link RpcClient}.
 */
public record TxReceipt(
        String transactionHash,
        BigInteger blockNumber,
        String status,
        boolean success,
        BigInteger gasUsed,
        String from,
        String to,
        String contractAddress,
        int logCount) {
}
