package io.web3forge.server.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Verifies the default configuration seeds a two-sided demo market on startup.
 */
@SpringBootTest
@AutoConfigureMockMvc
class DemoLiquidityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void seedsTwoSidedLadderForEachConfiguredMarket() throws Exception {
        String body = mockMvc.perform(get("/api/v1/exchange/orderbook/ETH-USDT?depth=10"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode book = objectMapper.readTree(body);
        assertThat(book.get("bids")).hasSize(6);
        assertThat(book.get("asks")).hasSize(6);
        assertThat(book.at("/bids/0/price").decimalValue()).isEqualByComparingTo("2997.00");
        // Quantity is sized for a ~6000 USDT notional at each level's own price: 6000 / 2997 = 2.002.
        assertThat(book.at("/bids/0/quantity").decimalValue()).isEqualByComparingTo("2.002");
        assertThat(book.at("/asks/0/price").decimalValue()).isEqualByComparingTo("3003.00");
        // 6000 / 3003 = 1.998.
        assertThat(book.at("/asks/0/quantity").decimalValue()).isEqualByComparingTo("1.998");
        // Best bid is the highest, best ask is the lowest.
        assertThat(book.at("/bids/5/price").decimalValue()).isEqualByComparingTo("2982.00");
        assertThat(book.at("/asks/5/price").decimalValue()).isEqualByComparingTo("3018.00");

        String accountBody = mockMvc.perform(get("/api/v1/exchange/accounts/" + DemoLiquidityInitializer.DEMO_USER))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode account = objectMapper.readTree(accountBody);
        assertThat(account.at("/frozen/USDT").decimalValue()).isPositive();
        assertThat(account.at("/frozen/ETH").decimalValue()).isPositive();

        String marketsBody = mockMvc.perform(get("/api/v1/exchange/markets"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode markets = objectMapper.readTree(marketsBody).get("markets");
        assertThat(markets).hasSize(3);
        for (JsonNode market : markets) {
            String symbol = market.get("symbol").asText();
            JsonNode ladder = objectMapper.readTree(mockMvc.perform(get("/api/v1/exchange/orderbook/" + symbol))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(ladder.get("bids").size()).as("bids for %s", symbol).isEqualTo(6);
            assertThat(ladder.get("asks").size()).as("asks for %s", symbol).isEqualTo(6);
            // A valid ladder must never be crossed.
            assertThat(ladder.at("/bids/0/price").decimalValue())
                    .isLessThan(ladder.at("/asks/0/price").decimalValue());
        }
    }
}
