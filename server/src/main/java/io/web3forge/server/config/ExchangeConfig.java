package io.web3forge.server.config;

import io.web3forge.exchange.engine.MatchingEngine;
import io.web3forge.exchange.model.MarketConfig;
import io.web3forge.exchange.service.ExchangeService;
import io.web3forge.wallet.TransferService;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the exchange core from configuration.
 */
@Configuration
@EnableConfigurationProperties(Web3ForgeProperties.class)
public class ExchangeConfig {

    @Bean
    public ExchangeService exchangeService(Web3ForgeProperties properties) {
        Web3ForgeProperties.Exchange exchange = properties.getExchange();
        List<MarketConfig> markets = exchange.getMarkets().stream()
                .map(m -> new MarketConfig(
                        m.getSymbol(), m.getBaseAsset(), m.getQuoteAsset(), m.getPriceScale(), m.getQuantityScale(),
                        m.getMinQuantity(), m.getMinNotional()))
                .toList();
        if (markets.isEmpty()) {
            throw new IllegalStateException("At least one web3forge.exchange.markets entry is required");
        }
        MatchingEngine engine = new MatchingEngine(markets.stream().map(MarketConfig::symbol).toList());
        return new ExchangeService(engine, markets, exchange.getMakerFeeRate(), exchange.getTakerFeeRate());
    }

    @Bean
    public TransferService transferService() {
        return new TransferService();
    }
}
