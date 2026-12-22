package io.web3forge.wallet;

import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * Outcome of a broadcast transfer.
 *
 * @param txHash              hash returned by the node
 * @param from                checksummed sender address
 * @param to                  recipient address (for ERC-20 transfers the token contract is the tx target)
 * @param asset               {@code NATIVE} or {@code ERC20}
 * @param tokenContract       token contract for ERC-20 transfers, otherwise {@code null}
 * @param recipient           final recipient of the funds
 * @param amount              amount in the smallest unit (wei / token base units)
 * @param chainId             chain id used for signing
 * @param nonce               sender nonce
 * @param gasLimit            gas limit attached to the transaction
 * @param maxFeePerGas        EIP-1559 max fee per gas
 * @param maxPriorityFeePerGas EIP-1559 priority fee per gas
 */
public record TransferResult(
        String txHash,
        String from,
        String to,
        String asset,
        String tokenContract,
        String recipient,
        BigInteger amount,
        long chainId,
        BigInteger nonce,
        BigInteger gasLimit,
        BigInteger maxFeePerGas,
        BigInteger maxPriorityFeePerGas) {
}
