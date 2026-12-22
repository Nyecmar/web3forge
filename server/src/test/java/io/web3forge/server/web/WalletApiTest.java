package io.web3forge.server.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = "web3forge.demo.liquidity=false")
@AutoConfigureMockMvc
class WalletApiTest {

    private static final String HARDHAT_KEY = "0xac0974bec39a17e36ba4a6b4d238ff944bacb478cbed5efcae784d7bf4f2ff80";
    private static final String HARDHAT_ADDRESS = "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266";
    private static final String HARDHAT_MNEMONIC = "test test test test test test test test test test test junk";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private JsonNode call(MockHttpServletRequestBuilder builder, Object body, int expectedStatus) throws Exception {
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
        }
        MvcResult result = mockMvc.perform(builder).andExpect(status().is(expectedStatus)).andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    @Test
    void generatesWalletAndOptionallyEncryptsKeystore() throws Exception {
        JsonNode wallet = call(post("/api/v1/wallets/generate"),
                Map.of("words", 12, "password", "S3cure-Passphrase!"), 200);
        String mnemonic = wallet.get("mnemonic").asText();
        assertThat(mnemonic.split(" ")).hasSize(12);
        assertThat(wallet.get("address").asText()).matches("^0x[0-9a-fA-F]{40}$");
        assertThat(wallet.get("privateKey").asText()).matches("^0x[0-9a-f]{64}$");
        assertThat(wallet.get("derivationPath").asText()).isEqualTo("m/44'/60'/0'/0/0");
        assertThat(wallet.get("index").asInt()).isZero();
        assertThat(wallet.get("keystore").asText()).contains("\"crypto\"");

        // Without a password no keystore is created.
        JsonNode noPassword = call(post("/api/v1/wallets/generate"), Map.of("words", 24), 200);
        assertThat(noPassword.get("mnemonic").asText().split(" ")).hasSize(24);
        assertThat(noPassword.has("keystore")).isFalse();

        // The keystore can be decrypted back to the same key.
        JsonNode decrypted = call(post("/api/v1/wallets/keystore/decrypt"),
                Map.of("keystore", wallet.get("keystore").asText(), "password", "S3cure-Passphrase!"), 200);
        assertThat(decrypted.get("address").asText()).isEqualTo(wallet.get("address").asText());
        assertThat(decrypted.get("privateKey").asText()).isEqualTo(wallet.get("privateKey").asText());

        JsonNode wrong = call(post("/api/v1/wallets/keystore/decrypt"),
                Map.of("keystore", wallet.get("keystore").asText(), "password", "wrong-password"), 400);
        assertThat(wrong.get("code").asText()).isEqualTo("WALLET_ERROR");
    }

    @Test
    void importsKnownMnemonicAndDerivesAccounts() throws Exception {
        JsonNode imported = call(post("/api/v1/wallets/import/mnemonic"),
                Map.of("mnemonic", HARDHAT_MNEMONIC, "index", 0), 200);
        assertThat(imported.get("address").asText()).isEqualTo(HARDHAT_ADDRESS);
        assertThat(imported.get("privateKey").asText()).isEqualTo(HARDHAT_KEY);
        assertThat(imported.get("mnemonic").asText()).isEqualTo(HARDHAT_MNEMONIC);

        JsonNode derived = call(post("/api/v1/wallets/derive"),
                Map.of("mnemonic", HARDHAT_MNEMONIC, "startIndex", 0, "count", 3), 200);
        assertThat(derived.get("pathPrefix").asText()).isEqualTo("m/44'/60'/0'/0");
        assertThat(derived.get("accounts")).hasSize(3);
        assertThat(derived.at("/accounts/0/address").asText()).isEqualTo(HARDHAT_ADDRESS);
        assertThat(derived.at("/accounts/1/address").asText()).isEqualTo("0x70997970C51812dc3A010C7d01b50e0d17dc79C8");
        assertThat(derived.at("/accounts/0").has("privateKey")).isFalse();

        JsonNode withKeys = call(post("/api/v1/wallets/derive"),
                Map.of("mnemonic", HARDHAT_MNEMONIC, "startIndex", 1, "count", 1, "includePrivateKeys", true), 200);
        assertThat(withKeys.at("/accounts/0/privateKey").asText())
                .isEqualTo("0x59c6995e998f97a5a0044966f0945389dc9e86dae88c7a8412f4603b6b78690d");
        assertThat(withKeys.at("/accounts/0/path").asText()).isEqualTo("m/44'/60'/0'/0/1");

        JsonNode byKey = call(post("/api/v1/wallets/import/private-key"),
                Map.of("privateKey", HARDHAT_KEY), 200);
        assertThat(byKey.get("address").asText()).isEqualTo(HARDHAT_ADDRESS);
        assertThat(byKey.get("privateKey").asText()).isEqualTo(HARDHAT_KEY);
    }

    @Test
    void signsAndVerifiesMessages() throws Exception {
        String message = "Web3Forge says hello 你好";
        JsonNode signed = call(post("/api/v1/wallets/sign-message"),
                Map.of("privateKey", HARDHAT_KEY, "message", message), 200);
        assertThat(signed.get("address").asText()).isEqualTo(HARDHAT_ADDRESS);
        String signature = signed.get("signature").asText();
        assertThat(signature).matches("^0x[0-9a-f]{130}$");

        JsonNode verified = call(post("/api/v1/wallets/verify-message"),
                Map.of("address", HARDHAT_ADDRESS, "message", message, "signature", signature), 200);
        assertThat(verified.get("valid").asBoolean()).isTrue();
        assertThat(verified.get("recoveredAddress").asText()).isEqualTo(HARDHAT_ADDRESS);

        JsonNode tampered = call(post("/api/v1/wallets/verify-message"),
                Map.of("address", HARDHAT_ADDRESS, "message", message + "!", "signature", signature), 200);
        assertThat(tampered.get("valid").asBoolean()).isFalse();
        assertThat(tampered.get("recoveredAddress").asText()).isNotEqualTo(HARDHAT_ADDRESS);

        JsonNode garbage = call(post("/api/v1/wallets/verify-message"),
                Map.of("address", HARDHAT_ADDRESS, "message", message, "signature", "0x1234"), 200);
        assertThat(garbage.get("valid").asBoolean()).isFalse();
    }

    @Test
    void signsEip1559AndLegacyTransactions() throws Exception {
        Map<String, Object> eip1559 = new LinkedHashMap<>();
        eip1559.put("privateKey", HARDHAT_KEY);
        eip1559.put("type", "eip1559");
        eip1559.put("chainId", 11155111L);
        eip1559.put("nonce", "7");
        eip1559.put("maxPriorityFeePerGas", "1000000000");
        eip1559.put("maxFeePerGas", "20000000000");
        eip1559.put("gasLimit", "21000");
        eip1559.put("to", "0x70997970C51812dc3A010C7d01b50e0d17dc79C8");
        eip1559.put("value", "1000000000000000000");
        JsonNode signed = call(post("/api/v1/wallets/sign-transaction"), eip1559, 200);
        assertThat(signed.get("type").asText()).isEqualTo("eip1559");
        assertThat(signed.get("rawTransaction").asText()).startsWith("0x02");
        assertThat(signed.get("txHash").asText()).matches("^0x[0-9a-f]{64}$");
        assertThat(signed.get("from").asText()).isEqualTo(HARDHAT_ADDRESS);
        assertThat(signed.get("chainId").asLong()).isEqualTo(11155111L);
        assertThat(signed.get("nonce").asText()).isEqualTo("7");

        Map<String, Object> legacy = new LinkedHashMap<>();
        legacy.put("privateKey", HARDHAT_KEY);
        legacy.put("type", "legacy");
        legacy.put("chainId", 1L);
        legacy.put("nonce", "0");
        legacy.put("gasPrice", "10000000000");
        legacy.put("gasLimit", "21000");
        legacy.put("to", "0x70997970C51812dc3A010C7d01b50e0d17dc79C8");
        legacy.put("value", "0");
        JsonNode legacySigned = call(post("/api/v1/wallets/sign-transaction"), legacy, 200);
        assertThat(legacySigned.get("type").asText()).isEqualTo("legacy");
        assertThat(legacySigned.get("rawTransaction").asText()).startsWith("0xf8");
        assertThat(legacySigned.get("from").asText()).isEqualTo(HARDHAT_ADDRESS);

        // Missing maxFeePerGas is a clear client error.
        Map<String, Object> broken = new LinkedHashMap<>(eip1559);
        broken.remove("maxFeePerGas");
        JsonNode error = call(post("/api/v1/wallets/sign-transaction"), broken, 400);
        assertThat(error.get("code").asText()).isEqualTo("WALLET_ERROR");
        assertThat(error.get("message").asText()).contains("maxFeePerGas");

        // Unsupported type.
        Map<String, Object> unknownType = new LinkedHashMap<>(legacy);
        unknownType.put("type", "eip4844");
        JsonNode typeError = call(post("/api/v1/wallets/sign-transaction"), unknownType, 400);
        assertThat(typeError.get("message").asText()).contains("Unsupported transaction type");
    }

    @Test
    void validatesAddressesMnemonicsAndRejectsBadInput() throws Exception {
        JsonNode valid = call(get("/api/v1/wallets/validate/address/" + HARDHAT_ADDRESS), null, 200);
        assertThat(valid.get("valid").asBoolean()).isTrue();
        assertThat(valid.get("checksumAddress").asText()).isEqualTo(HARDHAT_ADDRESS);

        JsonNode invalid = call(get("/api/v1/wallets/validate/address/0x1234"), null, 200);
        assertThat(invalid.get("valid").asBoolean()).isFalse();
        assertThat(invalid.has("checksumAddress")).isFalse();

        JsonNode mnemonic = call(post("/api/v1/wallets/validate/mnemonic"), Map.of("mnemonic", HARDHAT_MNEMONIC), 200);
        assertThat(mnemonic.get("valid").asBoolean()).isTrue();
        assertThat(mnemonic.get("wordCount").asInt()).isEqualTo(12);

        JsonNode badMnemonic = call(post("/api/v1/wallets/validate/mnemonic"),
                Map.of("mnemonic", "test test test test test test test test test test test test"), 200);
        assertThat(badMnemonic.get("valid").asBoolean()).isFalse();

        JsonNode badWords = call(post("/api/v1/wallets/generate"), Map.of("words", 13), 400);
        assertThat(badWords.get("message").asText()).contains("Word count");

        JsonNode badKey = call(post("/api/v1/wallets/import/private-key"), Map.of("privateKey", "0x1234"), 400);
        assertThat(badKey.get("message").asText()).contains("32 bytes");

        JsonNode weakPassword = call(post("/api/v1/wallets/keystore/encrypt"),
                Map.of("privateKey", HARDHAT_KEY, "password", "short"), 400);
        assertThat(weakPassword.get("message").asText()).contains("at least 8");

        // Chain endpoints: unknown network is a clean 400, never a leaked stack trace.
        JsonNode unknownNetwork = call(get("/api/v1/chain/unknown-net/status"), null, 400);
        assertThat(unknownNetwork.get("code").asText()).isEqualTo("WALLET_ERROR");
        assertThat(unknownNetwork.get("message").asText()).contains("Unknown network");

        JsonNode networks = call(get("/api/v1/chain/networks"), null, 200);
        assertThat(networks.get("networks").size()).isGreaterThanOrEqualTo(3);
        assertThat(networks.at("/networks/0/name").asText()).isEqualTo("ethereum");
    }
}
