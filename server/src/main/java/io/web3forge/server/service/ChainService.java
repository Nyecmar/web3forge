package io.web3forge.server.service;

import io.web3forge.server.config.Web3ForgeProperties;
import io.web3forge.wallet.RpcClient;
import io.web3forge.wallet.TransferService;
import io.web3forge.wallet.WalletException;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

/**
 * Holds one lazily created {@link RpcClient} per configured network and exposes the
 * {@link TransferService}. Clients are closed when the application shuts down.
 */
@Service
public class ChainService {

    private final Web3ForgeProperties properties;
    private final TransferService transferService;
    private final Map<String, RpcClient> clients = new ConcurrentHashMap<>();

    public ChainService(Web3ForgeProperties properties, TransferService transferService) {
        this.properties = properties;
        this.transferService = transferService;
    }

    public TransferService transferService() {
        return transferService;
    }

    public List<NetworkInfo> networks() {
        List<NetworkInfo> list = new ArrayList<>();
        properties.getRpc().getNetworks().forEach((name, url) -> list.add(new NetworkInfo(name, url)));
        return list;
    }

    public RpcClient rpc(String network) {
        String key = normalize(network);
        Map<String, String> configured = properties.getRpc().getNetworks();
        String url = configured.get(key);
        if (url == null || url.isBlank()) {
            throw new WalletException("Unknown network '" + network + "'. Available networks: " + configured.keySet());
        }
        return clients.computeIfAbsent(key, k -> new RpcClient(url));
    }

    private static String normalize(String network) {
        if (network == null || network.isBlank()) {
            throw new WalletException("network is required");
        }
        return network.trim().toLowerCase(Locale.ROOT);
    }

    @PreDestroy
    public void close() {
        clients.values().forEach(RpcClient::close);
        clients.clear();
    }

    public record NetworkInfo(String name, String rpcUrl) {
    }

    /** Utility used by controllers to keep network maps ordered. */
    public Map<String, String> networkUrls() {
        return new LinkedHashMap<>(properties.getRpc().getNetworks());
    }
}
