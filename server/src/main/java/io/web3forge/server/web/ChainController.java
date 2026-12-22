package io.web3forge.server.web;

import io.web3forge.server.service.ChainService;
import io.web3forge.wallet.RpcClient;
import io.web3forge.wallet.TransferResult;
import io.web3forge.wallet.TxReceipt;
import io.web3forge.wallet.UnitConverter;
import io.web3forge.wallet.WalletException;
import io.web3forge.wallet.WalletService;
import java.math.BigInteger;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * JSON-RPC gateway to the configured EVM networks. Supports native/token balances, nonce and gas
 * lookups, raw transaction broadcasting, receipt polling and one-call EIP-1559 transfers.
 */
@RestController
@RequestMapping("/api/v1/chain")
public class ChainController {

    private final ChainService chainService;

    public ChainController(ChainService chainService) {
        this.chainService = chainService;
    }

    @GetMapping("/networks")
    public NetworksResponse networks() {
        return new NetworksResponse(chainService.networks());
    }

    @GetMapping("/{network}/status")
    public ChainStatusResponse status(@PathVariable String network) {
        RpcClient rpc = chainService.rpc(network);
        return new ChainStatusResponse(network.toLowerCase(), rpc.getChainId(), rpc.getBlockNumber().toString());
    }

    @GetMapping("/{network}/balance/{address}")
    public BalanceResponse balance(@PathVariable String network, @PathVariable String address) {
        RpcClient rpc = chainService.rpc(network);
        String checksummed = WalletService.toChecksumAddress(address);
        BigInteger wei = rpc.getBalance(checksummed);
        return new BalanceResponse(network.toLowerCase(), checksummed, wei.toString(), UnitConverter.formatUnits(wei, 18));
    }

    @GetMapping("/{network}/nonce/{address}")
    public NonceResponse nonce(@PathVariable String network, @PathVariable String address) {
        RpcClient rpc = chainService.rpc(network);
        String checksummed = WalletService.toChecksumAddress(address);
        return new NonceResponse(network.toLowerCase(), checksummed, rpc.getNonce(checksummed).toString());
    }

    @GetMapping("/{network}/gas-price")
    public GasPriceResponse gasPrice(@PathVariable String network) {
        RpcClient rpc = chainService.rpc(network);
        BigInteger gasPrice = rpc.getGasPrice();
        return new GasPriceResponse(network.toLowerCase(), gasPrice.toString(), UnitConverter.formatUnits(gasPrice, 9));
    }

    @GetMapping("/{network}/token/{token}/balance/{owner}")
    public TokenBalanceResponse tokenBalance(@PathVariable String network, @PathVariable String token, @PathVariable String owner) {
        RpcClient rpc = chainService.rpc(network);
        String tokenAddress = WalletService.toChecksumAddress(token);
        String ownerAddress = WalletService.toChecksumAddress(owner);
        BigInteger raw = rpc.getErc20Balance(tokenAddress, ownerAddress);

        String symbol = null;
        try {
            symbol = rpc.getErc20Symbol(tokenAddress);
        } catch (WalletException ignored) {
            // Non-standard tokens may not expose symbol(); balance is still returned.
        }
        int decimals = 18;
        try {
            decimals = rpc.getErc20Decimals(tokenAddress);
        } catch (WalletException ignored) {
            // Fall back to 18 decimals for tokens without decimals().
        }
        return new TokenBalanceResponse(network.toLowerCase(), tokenAddress, ownerAddress, symbol, decimals,
                raw.toString(), UnitConverter.formatUnits(raw, decimals));
    }

    @GetMapping("/{network}/tx/{hash}")
    public ResponseEntity<Object> transaction(@PathVariable String network, @PathVariable String hash) {
        RpcClient rpc = chainService.rpc(network);
        Optional<TxReceipt> receipt = rpc.getTransactionReceipt(hash);
        if (receipt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(ApiError.of("TX_NOT_FOUND", "Transaction not found or still pending: " + hash));
        }
        return ResponseEntity.ok(receipt.get());
    }

    @PostMapping("/{network}/broadcast")
    public BroadcastResponse broadcast(@PathVariable String network, @RequestBody BroadcastRequest request) {
        if (request == null) {
            throw new WalletException("Request body is required");
        }
        RpcClient rpc = chainService.rpc(network);
        String txHash = rpc.sendRawTransaction(request.rawTransaction());
        return new BroadcastResponse(network.toLowerCase(), txHash);
    }

    @PostMapping("/{network}/transfer/native")
    public TransferResult transferNative(@PathVariable String network, @RequestBody NativeTransferRequest request) {
        if (request == null) {
            throw new WalletException("Request body is required");
        }
        RpcClient rpc = chainService.rpc(network);
        return chainService.transferService().sendNative(
                rpc, request.privateKey(), request.to(), UnitConverter.parseDecimal(request.amount(), "amount"));
    }

    @PostMapping("/{network}/transfer/erc20")
    public TransferResult transferErc20(@PathVariable String network, @RequestBody Erc20TransferRequest request) {
        if (request == null) {
            throw new WalletException("Request body is required");
        }
        RpcClient rpc = chainService.rpc(network);
        BigInteger rawAmount = parseRawAmount(request.amount());
        return chainService.transferService().sendErc20(
                rpc, request.privateKey(), request.token(), request.to(), rawAmount);
    }

    private static BigInteger parseRawAmount(String amount) {
        if (amount == null || amount.isBlank()) {
            throw new WalletException("amount is required (in the token's smallest unit)");
        }
        try {
            BigInteger value = new BigInteger(amount.trim());
            if (value.signum() <= 0) {
                throw new WalletException("amount must be greater than zero");
            }
            return value;
        } catch (NumberFormatException e) {
            throw new WalletException("amount must be an integer in the token's smallest unit");
        }
    }

    // ------------------------------------------------------------------ DTOs

    public record NetworksResponse(List<ChainService.NetworkInfo> networks) {
    }

    public record ChainStatusResponse(String network, long chainId, String blockNumber) {
    }

    public record BalanceResponse(String network, String address, String balanceWei, String balance) {
    }

    public record NonceResponse(String network, String address, String nonce) {
    }

    public record GasPriceResponse(String network, String gasPriceWei, String gasPriceGwei) {
    }

    public record TokenBalanceResponse(
            String network, String token, String owner, String symbol, int decimals, String balance, String formatted) {
    }

    public record BroadcastRequest(String rawTransaction) {
    }

    public record BroadcastResponse(String network, String txHash) {
    }

    public record NativeTransferRequest(String privateKey, String to, String amount) {
    }

    public record Erc20TransferRequest(String privateKey, String token, String to, String amount) {
    }
}
