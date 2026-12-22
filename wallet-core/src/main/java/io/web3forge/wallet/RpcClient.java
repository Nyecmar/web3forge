package io.web3forge.wallet;

import java.io.IOException;
import java.math.BigInteger;
import java.util.Optional;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.core.DefaultBlockParameterName;
import org.web3j.protocol.core.Request;
import org.web3j.protocol.core.Response;
import org.web3j.protocol.core.methods.request.Transaction;
import org.web3j.protocol.core.methods.response.EthBlock;
import org.web3j.protocol.core.methods.response.EthCall;
import org.web3j.protocol.core.methods.response.EthChainId;
import org.web3j.protocol.core.methods.response.EthEstimateGas;
import org.web3j.protocol.core.methods.response.EthGetTransactionReceipt;
import org.web3j.protocol.core.methods.response.TransactionReceipt;
import org.web3j.protocol.http.HttpService;

/**
 * Thin JSON-RPC client over web3j for the read/broadcast operations a wallet needs.
 * Every method translates transport and node errors into {@link WalletException}.
 */
public class RpcClient implements AutoCloseable {

    private final String rpcUrl;
    private final Web3j web3j;

    public RpcClient(String rpcUrl) {
        if (rpcUrl == null || rpcUrl.isBlank()) {
            throw new WalletException("RPC URL is required");
        }
        this.rpcUrl = rpcUrl;
        this.web3j = Web3j.build(new HttpService(rpcUrl));
    }

    public String getRpcUrl() {
        return rpcUrl;
    }

    public long getChainId() {
        return send(web3j.ethChainId()).getChainId().longValueExact();
    }

    public BigInteger getBlockNumber() {
        return send(web3j.ethBlockNumber()).getBlockNumber();
    }

    public BigInteger getBalance(String address) {
        String normalized = WalletService.normalizeAddress(address);
        return send(web3j.ethGetBalance(normalized, DefaultBlockParameterName.LATEST)).getBalance();
    }

    public BigInteger getNonce(String address) {
        String normalized = WalletService.normalizeAddress(address);
        return send(web3j.ethGetTransactionCount(normalized, DefaultBlockParameterName.LATEST)).getTransactionCount();
    }

    public BigInteger getGasPrice() {
        return send(web3j.ethGasPrice()).getGasPrice();
    }

    /**
     * Returns the base fee per gas of the latest block, or {@code null} on pre-London chains.
     */
    public BigInteger getBaseFeePerGas() {
        EthBlock.Block block = send(web3j.ethGetBlockByNumber(DefaultBlockParameterName.LATEST, false)).getBlock();
        if (block == null || block.getBaseFeePerGas() == null) {
            return null;
        }
        return block.getBaseFeePerGas();
    }

    public BigInteger estimateGas(String from, String to, BigInteger valueWei, String data) {
        Transaction tx = Transaction.createFunctionCallTransaction(
                WalletService.normalizeAddress(from),
                null,
                null,
                null,
                WalletService.normalizeAddress(to),
                valueWei == null ? BigInteger.ZERO : valueWei,
                TransactionSigner.normalizeData(data));
        EthEstimateGas response = send(web3j.ethEstimateGas(tx));
        if (response.hasError()) {
            throw new WalletException("Gas estimation failed: " + response.getError().getMessage());
        }
        BigInteger amountUsed = response.getAmountUsed();
        if (amountUsed == null || amountUsed.signum() <= 0) {
            throw new WalletException("Node returned an invalid gas estimate");
        }
        return amountUsed;
    }

    /**
     * Broadcasts a signed transaction and returns its hash.
     */
    public String sendRawTransaction(String rawTransactionHex) {
        String raw = TransactionSigner.normalizeData(rawTransactionHex);
        if ("0x".equals(raw)) {
            throw new WalletException("Raw transaction is required");
        }
        var response = send(web3j.ethSendRawTransaction(raw));
        if (response.hasError()) {
            throw new WalletException("Transaction rejected: " + response.getError().getMessage());
        }
        String hash = response.getTransactionHash();
        if (hash == null || hash.isBlank()) {
            throw new WalletException("Node did not return a transaction hash");
        }
        return hash;
    }

    public Optional<TxReceipt> getTransactionReceipt(String txHash) {
        if (txHash == null || txHash.isBlank()) {
            throw new WalletException("Transaction hash is required");
        }
        EthGetTransactionReceipt response = send(web3j.ethGetTransactionReceipt(txHash.trim()));
        return response.getTransactionReceipt().map(this::toReceipt);
    }

    /**
     * Executes a read-only {@code eth_call}.
     */
    public String call(String to, String data) {
        Transaction tx = Transaction.createEthCallTransaction(null, WalletService.normalizeAddress(to), TransactionSigner.normalizeData(data));
        EthCall response = send(web3j.ethCall(tx, DefaultBlockParameterName.LATEST));
        if (response.hasError()) {
            throw new WalletException("eth_call failed: " + response.getError().getMessage());
        }
        if (response.isReverted()) {
            throw new WalletException("Contract call reverted: " + response.getRevertReason());
        }
        if (response.getValue() == null) {
            throw new WalletException("Node returned no data for eth_call");
        }
        return response.getValue();
    }

    public BigInteger getErc20Balance(String tokenAddress, String owner) {
        return Erc20Codec.decodeUint256(call(tokenAddress, Erc20Codec.encodeBalanceOf(owner)));
    }

    public String getErc20Symbol(String tokenAddress) {
        return Erc20Codec.decodeString(call(tokenAddress, Erc20Codec.encodeSymbol()));
    }

    public String getErc20Name(String tokenAddress) {
        return Erc20Codec.decodeString(call(tokenAddress, Erc20Codec.encodeName()));
    }

    public int getErc20Decimals(String tokenAddress) {
        BigInteger decimals = Erc20Codec.decodeUint256(call(tokenAddress, Erc20Codec.encodeDecimals()));
        if (decimals.compareTo(BigInteger.valueOf(77)) > 0) {
            throw new WalletException("Token reports unreasonable decimals: " + decimals);
        }
        return decimals.intValueExact();
    }

    private TxReceipt toReceipt(TransactionReceipt receipt) {
        String status = receipt.getStatus();
        boolean success = receipt.isStatusOK();
        return new TxReceipt(
                receipt.getTransactionHash(),
                receipt.getBlockNumber(),
                status,
                success,
                receipt.getGasUsed(),
                receipt.getFrom(),
                receipt.getTo(),
                receipt.getContractAddress(),
                receipt.getLogs() == null ? 0 : receipt.getLogs().size());
    }

    private <T extends Response<?>> T send(Request<?, T> request) {
        try {
            T response = request.send();
            if (response.hasError()) {
                throw new WalletException("RPC error " + response.getError().getCode() + ": " + response.getError().getMessage());
            }
            return response;
        } catch (IOException e) {
            throw new WalletException("RPC request to " + rpcUrl + " failed: " + e.getMessage(), e);
        }
    }

    @Override
    public void close() {
        web3j.shutdown();
    }
}
