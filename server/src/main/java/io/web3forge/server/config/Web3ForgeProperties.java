package io.web3forge.server.config;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Strongly typed configuration bound from the {@code web3forge.*} prefix in application.yml.
 */
@ConfigurationProperties(prefix = "web3forge")
public class Web3ForgeProperties {

    private Rpc rpc = new Rpc();
    private Exchange exchange = new Exchange();
    private Demo demo = new Demo();

    public Rpc getRpc() {
        return rpc;
    }

    public void setRpc(Rpc rpc) {
        this.rpc = rpc;
    }

    public Exchange getExchange() {
        return exchange;
    }

    public void setExchange(Exchange exchange) {
        this.exchange = exchange;
    }

    public Demo getDemo() {
        return demo;
    }

    public void setDemo(Demo demo) {
        this.demo = demo;
    }

    public static class Rpc {
        /** Network name -> JSON-RPC endpoint URL. */
        private Map<String, String> networks = new LinkedHashMap<>();

        public Map<String, String> getNetworks() {
            return networks;
        }

        public void setNetworks(Map<String, String> networks) {
            this.networks = networks;
        }
    }

    public static class Exchange {
        private BigDecimal makerFeeRate = new BigDecimal("0.0002");
        private BigDecimal takerFeeRate = new BigDecimal("0.0005");
        private List<Market> markets = new ArrayList<>();

        public BigDecimal getMakerFeeRate() {
            return makerFeeRate;
        }

        public void setMakerFeeRate(BigDecimal makerFeeRate) {
            this.makerFeeRate = makerFeeRate;
        }

        public BigDecimal getTakerFeeRate() {
            return takerFeeRate;
        }

        public void setTakerFeeRate(BigDecimal takerFeeRate) {
            this.takerFeeRate = takerFeeRate;
        }

        public List<Market> getMarkets() {
            return markets;
        }

        public void setMarkets(List<Market> markets) {
            this.markets = markets;
        }
    }

    public static class Market {
        private String symbol;
        private String baseAsset;
        private String quoteAsset;
        private int priceScale = 2;
        private int quantityScale = 4;
        private BigDecimal minQuantity = BigDecimal.ZERO;
        private BigDecimal minNotional = BigDecimal.ZERO;

        public String getSymbol() {
            return symbol;
        }

        public void setSymbol(String symbol) {
            this.symbol = symbol;
        }

        public String getBaseAsset() {
            return baseAsset;
        }

        public void setBaseAsset(String baseAsset) {
            this.baseAsset = baseAsset;
        }

        public String getQuoteAsset() {
            return quoteAsset;
        }

        public void setQuoteAsset(String quoteAsset) {
            this.quoteAsset = quoteAsset;
        }

        public int getPriceScale() {
            return priceScale;
        }

        public void setPriceScale(int priceScale) {
            this.priceScale = priceScale;
        }

        public int getQuantityScale() {
            return quantityScale;
        }

        public void setQuantityScale(int quantityScale) {
            this.quantityScale = quantityScale;
        }

        public BigDecimal getMinQuantity() {
            return minQuantity;
        }

        public void setMinQuantity(BigDecimal minQuantity) {
            this.minQuantity = minQuantity;
        }

        public BigDecimal getMinNotional() {
            return minNotional;
        }

        public void setMinNotional(BigDecimal minNotional) {
            this.minNotional = minNotional;
        }
    }

    public static class Demo {
        /** Whether to seed a demo market maker ladder on startup. */
        private boolean liquidity = true;
        /** Reference mid price per symbol used by the demo market maker. */
        private Map<String, BigDecimal> referencePrices = new LinkedHashMap<>();

        public boolean isLiquidity() {
            return liquidity;
        }

        public void setLiquidity(boolean liquidity) {
            this.liquidity = liquidity;
        }

        public Map<String, BigDecimal> getReferencePrices() {
            return referencePrices;
        }

        public void setReferencePrices(Map<String, BigDecimal> referencePrices) {
            this.referencePrices = referencePrices;
        }
    }
}
