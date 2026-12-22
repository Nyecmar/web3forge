package io.web3forge.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.web3j.utils.Numeric;

class RpcClientTest {

    private static final String ADDRESS = "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266";
    private static final String TOKEN = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48";
    private static final String TX_HASH = "0x" + "ab".repeat(32);
    private static final Pattern METHOD = Pattern.compile("\"method\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*(\\d+)");

    private static HttpServer server;
    private static String baseUrl;
    private static volatile String lastRequest;
    private RpcClient client;

    @BeforeAll
    static void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", RpcClientTest::handle);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterAll
    static void stopServer() {
        server.stop(0);
    }

    @BeforeEach
    void setUp() {
        client = new RpcClient(baseUrl);
        lastRequest = null;
    }

    @Test
    void readsChainAndAccountState() {
        assertThat(client.getChainId()).isEqualTo(1L);
        assertThat(client.getBlockNumber()).isEqualTo(BigInteger.valueOf(16));
        assertThat(client.getBalance(ADDRESS)).isEqualTo(new BigInteger("1000000000000000000"));
        assertThat(client.getNonce(ADDRESS)).isEqualTo(BigInteger.valueOf(5));
        assertThat(client.getGasPrice()).isEqualTo(BigInteger.valueOf(1_000_000_000L));
        assertThat(client.getBaseFeePerGas()).isEqualTo(BigInteger.valueOf(1_000_000_000L));
        assertThat(client.estimateGas(ADDRESS, TOKEN, BigInteger.ONE, "0x")).isEqualTo(BigInteger.valueOf(21_000L));
    }

    @Test
    void broadcastsAndReadsReceipt() {
        String hash = client.sendRawTransaction("0x02f86b0180");
        assertThat(hash).isEqualTo(TX_HASH);
        assertThat(lastRequest).contains("eth_sendRawTransaction").contains("0x02f86b0180");

        Optional<TxReceipt> receipt = client.getTransactionReceipt(TX_HASH);
        assertThat(receipt).isPresent();
        assertThat(receipt.get().success()).isTrue();
        assertThat(receipt.get().blockNumber()).isEqualTo(BigInteger.valueOf(16));
        assertThat(receipt.get().gasUsed()).isEqualTo(BigInteger.valueOf(21_000L));
        assertThat(receipt.get().logCount()).isZero();

        assertThat(client.getTransactionReceipt("0x" + "de".repeat(32))).isEmpty();
    }

    @Test
    void readsErc20MetadataAndBalances() {
        assertThat(client.getErc20Balance(TOKEN, ADDRESS)).isEqualTo(BigInteger.valueOf(1_000_000L));
        assertThat(client.getErc20Symbol(TOKEN)).isEqualTo("USDT");
        assertThat(client.getErc20Name(TOKEN)).isEqualTo("Tether USD");
        assertThat(client.getErc20Decimals(TOKEN)).isEqualTo(6);
        assertThat(lastRequest).contains("eth_call");
    }

    @Test
    void translatesNodeErrorsIntoWalletException() {
        assertThatThrownBy(() -> client.call(TOKEN, "0xdeadbeef"))
                .isInstanceOf(WalletException.class)
                .hasMessageContaining("RPC error -32000");
        assertThatThrownBy(() -> client.sendRawTransaction("0x")).isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> client.getBalance("0xbad")).isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> new RpcClient("  ")).isInstanceOf(WalletException.class);
    }

    @Test
    void wrapsTransportFailures() {
        RpcClient unreachable = new RpcClient("http://127.0.0.1:1");
        try {
            assertThatThrownBy(unreachable::getChainId)
                    .isInstanceOf(WalletException.class)
                    .hasMessageContaining("RPC request");
        } finally {
            unreachable.close();
        }
    }

    private static void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        lastRequest = body;
        Matcher methodMatcher = METHOD.matcher(body);
        Matcher idMatcher = ID.matcher(body);
        String method = methodMatcher.find() ? methodMatcher.group(1) : "";
        String id = idMatcher.find() ? idMatcher.group(1) : "1";

        String result;
        switch (method) {
            case "eth_chainId" -> result = "\"0x1\"";
            case "eth_blockNumber" -> result = "\"0x10\"";
            case "eth_getBalance" -> result = "\"0xde0b6b3a7640000\"";
            case "eth_getTransactionCount" -> result = "\"0x5\"";
            case "eth_gasPrice" -> result = "\"0x3b9aca00\"";
            case "eth_estimateGas" -> result = "\"0x5208\"";
            case "eth_sendRawTransaction" -> result = "\"" + TX_HASH + "\"";
            case "eth_getBlockByNumber" -> result = latestBlock();
            case "eth_getTransactionReceipt" -> result = body.contains("dededede") ? "null" : receipt();
            case "eth_call" -> result = ethCall(body);
            default -> result = null;
        }

        String response = result == null
                ? "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"error\":{\"code\":-32000,\"message\":\"execution reverted: mock error\"}}"
                : "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":" + result + "}";
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static String ethCall(String body) {
        if (body.contains("0x70a08231")) { // balanceOf
            return "\"0x" + Numeric.toHexStringNoPrefixZeroPadded(BigInteger.valueOf(1_000_000L), 64) + "\"";
        }
        if (body.contains("0x95d89b41")) { // symbol
            return "\"" + abiString("USDT") + "\"";
        }
        if (body.contains("0x06fdde03")) { // name
            return "\"" + abiString("Tether USD") + "\"";
        }
        if (body.contains("0x313ce567")) { // decimals
            return "\"0x" + Numeric.toHexStringNoPrefixZeroPadded(BigInteger.valueOf(6), 64) + "\"";
        }
        return null;
    }

    private static String abiString(String value) {
        byte[] data = value.getBytes(StandardCharsets.UTF_8);
        int paddedLength = ((data.length + 31) / 32) * 32;
        StringBuilder sb = new StringBuilder("0x");
        sb.append(Numeric.toHexStringNoPrefixZeroPadded(BigInteger.valueOf(32), 64));
        sb.append(Numeric.toHexStringNoPrefixZeroPadded(BigInteger.valueOf(data.length), 64));
        sb.append(Numeric.toHexStringNoPrefix(data));
        sb.append("00".repeat(paddedLength - data.length));
        return sb.toString();
    }

    private static String receipt() {
        return "{\"transactionHash\":\"" + TX_HASH + "\",\"transactionIndex\":\"0x0\",\"blockHash\":\"0x"
                + "11".repeat(32) + "\",\"blockNumber\":\"0x10\",\"from\":\"" + ADDRESS.toLowerCase()
                + "\",\"to\":\"" + TOKEN.toLowerCase()
                + "\",\"cumulativeGasUsed\":\"0x5208\",\"gasUsed\":\"0x5208\",\"contractAddress\":null,"
                + "\"logs\":[],\"logsBloom\":\"0x" + "00".repeat(256) + "\",\"status\":\"0x1\",\"effectiveGasPrice\":\"0x3b9aca00\",\"type\":\"0x2\"}";
    }

    private static String latestBlock() {
        return "{\"number\":\"0x10\",\"hash\":\"0x" + "22".repeat(32) + "\",\"parentHash\":\"0x" + "33".repeat(32)
                + "\",\"nonce\":\"0x0000000000000000\",\"sha3Uncles\":\"0x" + "44".repeat(32)
                + "\",\"logsBloom\":\"0x" + "00".repeat(256) + "\",\"transactionsRoot\":\"0x" + "55".repeat(32)
                + "\",\"stateRoot\":\"0x" + "66".repeat(32) + "\",\"receiptsRoot\":\"0x" + "77".repeat(32)
                + "\",\"miner\":\"0x" + "88".repeat(20) + "\",\"difficulty\":\"0x0\",\"totalDifficulty\":\"0x0\","
                + "\"extraData\":\"0x\",\"size\":\"0x100\",\"gasLimit\":\"0x1c9c380\",\"gasUsed\":\"0x5208\","
                + "\"timestamp\":\"0x66000000\",\"transactions\":[],\"uncles\":[],\"baseFeePerGas\":\"0x3b9aca00\"}";
    }
}
