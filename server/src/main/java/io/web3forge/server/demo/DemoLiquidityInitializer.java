package io.web3forge.server.demo;

import io.web3forge.exchange.model.OrderRequest;
import io.web3forge.exchange.model.Side;
import io.web3forge.exchange.service.ExchangeService;
import io.web3forge.server.config.Web3ForgeProperties;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Seeds a simple market-making ladder so the built-in terminal is usable right after startup.
 * Everything here is simulated demo liquidity; disable with {@code web3forge.demo.liquidity=false}.
 */
@Component
public class DemoLiquidityInitializer {

    public static final String DEMO_USER = "demo-mm";
    private static final Logger log = LoggerFactory.getLogger(DemoLiquidityInitializer.class);
    private static final int LEVELS = 6;
    private static final BigDecimal LEVEL_STEP = new BigDecimal("0.001");
    private static final BigDecimal TARGET_NOTIONAL = new BigDecimal("6000");

    private final ExchangeService exchange;
    private final Web3ForgeProperties properties;

    public DemoLiquidityInitializer(ExchangeService exchange, Web3ForgeProperties properties) {
        this.exchange = exchange;
        this.properties = properties;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void seed() {
        if (!properties.getDemo().isLiquidity()) {
            return;
        }
        try {
            exchange.deposit(DEMO_USER, "USDT", new BigDecimal("1000000000"));
            int seeded = 0;
            for (Web3ForgeProperties.Market market : properties.getExchange().getMarkets()) {
                BigDecimal reference = properties.getDemo().getReferencePrices().get(market.getSymbol());
                if (reference == null || reference.signum() <= 0) {
                    continue;
                }
                exchange.deposit(DEMO_USER, market.getBaseAsset(), new BigDecimal("1000000"));
                for (int level = 1; level <= LEVELS; level++) {
                    BigDecimal offset = LEVEL_STEP.multiply(BigDecimal.valueOf(level));
                    BigDecimal bid = reference.multiply(BigDecimal.ONE.subtract(offset))
                            .setScale(market.getPriceScale(), RoundingMode.HALF_UP);
                    BigDecimal ask = reference.multiply(BigDecimal.ONE.add(offset))
                            .setScale(market.getPriceScale(), RoundingMode.HALF_UP);
                    BigDecimal bidQty = quantityFor(market, bid);
                    BigDecimal askQty = quantityFor(market, ask);
                    exchange.placeOrder(OrderRequest.limit(DEMO_USER, market.getSymbol(), Side.BUY, bid, bidQty));
                    exchange.placeOrder(OrderRequest.limit(DEMO_USER, market.getSymbol(), Side.SELL, ask, askQty));
                    seeded += 2;
                }
            }
            log.info("Seeded {} demo liquidity orders as user '{}'", seeded, DEMO_USER);
        } catch (RuntimeException e) {
            log.warn("Demo liquidity seeding skipped: {}", e.getMessage());
        }
    }

    private static BigDecimal quantityFor(Web3ForgeProperties.Market market, BigDecimal price) {
        BigDecimal quantity = TARGET_NOTIONAL.divide(price, market.getQuantityScale(), RoundingMode.HALF_UP);
        if (quantity.compareTo(market.getMinQuantity()) < 0) {
            quantity = market.getMinQuantity();
        }
        if (price.multiply(quantity).compareTo(market.getMinNotional()) < 0) {
            quantity = market.getMinNotional().divide(price, market.getQuantityScale(), RoundingMode.CEILING);
        }
        return quantity;
    }
}
