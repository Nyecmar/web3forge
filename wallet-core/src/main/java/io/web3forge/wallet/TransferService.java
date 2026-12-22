package io.web3forge.wallet;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;

/**
 * Builds, signs and broadcasts native and ERC-20 transfers using EIP-1559 fees.
 * Nonce, chain id, fees and gas are fetched from the node; signing always happens locally.
 */
public class TransferService {

    /** Default priority fee (tip) used when the node does not suggest one: 1 gwei. */
    public static final BigInteger DEFAULT_PRIORITY_FEE = UnitConverter.gweiToWei(1);
    private static final BigInteger MIN_GAS_LIMIT = BigInteger.valueOf(21_000L);
    private static final BigDecimal GAS_BUFFER = new BigDecimal("1.2");

    /**
     * Sends the native gas token (e.g. ETH) to an address.
     *
     * @param amountEth amount to send, denominated in the native token
     */
    public TransferResult sendNative(RpcClient rpc, String privateKey, String to, BigDecimal amountEth) {
        if (amountEth == null || amountEth.signum() <= 0) {
            throw new WalletException("Transfer amount must be greater than zero");
        }
        String from = WalletService.privateKeyToAddress(privateKey);
        String recipient = WalletService.toChecksumAddress(to);
        BigInteger value = UnitConverter.ethToWei(amountEth);
        long chainId = rpc.getChainId();
        BigInteger nonce = rpc.getNonce(from);
        BigInteger priorityFee = DEFAULT_PRIORITY_FEE;
        BigInteger maxFeePerGas = maxFee(rpc.getGasPrice(), priorityFee);
        BigInteger gasLimit = withBuffer(rpc.estimateGas(from, recipient, value, "0x"));
        SignedTransaction signed = TransactionSigner.signEip1559(
                privateKey, chainId, nonce, priorityFee, maxFeePerGas, gasLimit, recipient, value, "0x");
        String txHash = rpc.sendRawTransaction(signed.rawTransaction());
        return new TransferResult(
                txHash, from, recipient, "NATIVE", null, recipient, value, chainId, nonce, gasLimit, maxFeePerGas, priorityFee);
    }

    /**
     * Sends an ERC-20 token amount. {@code rawAmount} is expressed in the token's smallest unit.
     */
    public TransferResult sendErc20(RpcClient rpc, String privateKey, String tokenAddress, String to, BigInteger rawAmount) {
        if (rawAmount == null || rawAmount.signum() <= 0) {
            throw new WalletException("Transfer amount must be greater than zero");
        }
        String from = WalletService.privateKeyToAddress(privateKey);
        String token = WalletService.toChecksumAddress(tokenAddress);
        String recipient = WalletService.toChecksumAddress(to);
        String data = Erc20Codec.encodeTransfer(recipient, rawAmount);
        long chainId = rpc.getChainId();
        BigInteger nonce = rpc.getNonce(from);
        BigInteger priorityFee = DEFAULT_PRIORITY_FEE;
        BigInteger maxFeePerGas = maxFee(rpc.getGasPrice(), priorityFee);
        BigInteger gasLimit = withBuffer(rpc.estimateGas(from, token, BigInteger.ZERO, data));
        SignedTransaction signed = TransactionSigner.signEip1559(
                privateKey, chainId, nonce, priorityFee, maxFeePerGas, gasLimit, token, BigInteger.ZERO, data);
        String txHash = rpc.sendRawTransaction(signed.rawTransaction());
        return new TransferResult(
                txHash, from, token, "ERC20", token, recipient, rawAmount, chainId, nonce, gasLimit, maxFeePerGas, priorityFee);
    }

    /**
     * Derives a max fee per gas that is at least the priority fee and adds a safety margin over
     * the node's suggested gas price.
     */
    static BigInteger maxFee(BigInteger suggestedGasPrice, BigInteger priorityFee) {
        if (suggestedGasPrice == null || suggestedGasPrice.signum() <= 0) {
            // Without a node suggestion, allow for a base fee roughly equal to the tip.
            return priorityFee.multiply(BigInteger.TWO);
        }
        BigInteger maxFee = suggestedGasPrice.add(priorityFee);
        return maxFee.compareTo(priorityFee) < 0 ? priorityFee : maxFee;
    }

    static BigInteger withBuffer(BigInteger estimate) {
        if (estimate == null || estimate.signum() <= 0) {
            throw new WalletException("Unable to estimate gas for the transfer");
        }
        BigInteger buffered = new BigDecimal(estimate).multiply(GAS_BUFFER).setScale(0, RoundingMode.CEILING).toBigIntegerExact();
        return buffered.max(MIN_GAS_LIMIT);
    }
}
