package io.web3forge.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.math.BigInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TransferServiceTest {

    private static final String KEY = "0xac0974bec39a17e36ba4a6b4d238ff944bacb478cbed5efcae784d7bf4f2ff80";
    private static final String FROM = "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266";
    private static final String TO = "0x70997970C51812dc3A010C7d01b50e0d17dc79C8";
    private static final String TOKEN = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48";
    private static final String TX_HASH = "0x" + "ab".repeat(32);

    private RpcClient rpc;
    private TransferService transferService;

    @BeforeEach
    void setUp() {
        rpc = mock(RpcClient.class);
        transferService = new TransferService();
        when(rpc.getChainId()).thenReturn(11155111L);
        when(rpc.getNonce(FROM)).thenReturn(BigInteger.valueOf(3));
        when(rpc.getGasPrice()).thenReturn(BigInteger.valueOf(10_000_000_000L));
        when(rpc.estimateGas(eq(FROM), eq(TO), any(), anyString())).thenReturn(BigInteger.valueOf(21_000L));
        when(rpc.sendRawTransaction(anyString())).thenReturn(TX_HASH);
    }

    @Test
    void sendsNativeTransferWithEip1559Fees() {
        TransferResult result = transferService.sendNative(rpc, KEY, TO.toLowerCase(), new BigDecimal("0.25"));

        assertThat(result.txHash()).isEqualTo(TX_HASH);
        assertThat(result.from()).isEqualTo(FROM);
        assertThat(result.recipient()).isEqualTo(TO);
        assertThat(result.asset()).isEqualTo("NATIVE");
        assertThat(result.amount()).isEqualTo(UnitConverter.ethToWei("0.25"));
        assertThat(result.chainId()).isEqualTo(11155111L);
        assertThat(result.nonce()).isEqualTo(BigInteger.valueOf(3));
        assertThat(result.gasLimit()).isEqualTo(BigInteger.valueOf(25_200L)); // 21,000 * 1.2
        assertThat(result.maxPriorityFeePerGas()).isEqualTo(BigInteger.valueOf(1_000_000_000L));
        assertThat(result.maxFeePerGas()).isEqualTo(BigInteger.valueOf(11_000_000_000L));

        ArgumentCaptor<String> rawCaptor = ArgumentCaptor.forClass(String.class);
        verify(rpc).sendRawTransaction(rawCaptor.capture());
        SignedTransaction signed = TransactionSigner.signEip1559(
                KEY, 11155111L, BigInteger.valueOf(3), BigInteger.valueOf(1_000_000_000L),
                BigInteger.valueOf(11_000_000_000L), BigInteger.valueOf(25_200L), TO,
                UnitConverter.ethToWei("0.25"), "0x");
        assertThat(rawCaptor.getValue()).isEqualTo(signed.rawTransaction());
        assertThat(rawCaptor.getValue()).startsWith("0x02");
    }

    @Test
    void sendsErc20Transfer() {
        when(rpc.estimateGas(eq(FROM), eq(TOKEN), any(), anyString())).thenReturn(BigInteger.valueOf(50_000L));
        BigInteger amount = BigInteger.valueOf(1_000_000);

        TransferResult result = transferService.sendErc20(rpc, KEY, TOKEN, TO, amount);

        assertThat(result.asset()).isEqualTo("ERC20");
        assertThat(result.tokenContract()).isEqualTo(TOKEN);
        assertThat(result.to()).isEqualTo(TOKEN);
        assertThat(result.recipient()).isEqualTo(TO);
        assertThat(result.amount()).isEqualTo(amount);
        assertThat(result.gasLimit()).isEqualTo(BigInteger.valueOf(60_000L));

        ArgumentCaptor<String> dataCaptor = ArgumentCaptor.forClass(String.class);
        verify(rpc).estimateGas(eq(FROM), eq(TOKEN), eq(BigInteger.ZERO), dataCaptor.capture());
        assertThat(dataCaptor.getValue()).isEqualTo(Erc20Codec.encodeTransfer(TO, amount));
        assertThat(dataCaptor.getValue()).startsWith("0xa9059cbb");
    }

    @Test
    void rejectsInvalidTransfersBeforeTouchingTheNode() {
        assertThatThrownBy(() -> transferService.sendNative(rpc, KEY, TO, BigDecimal.ZERO)).isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> transferService.sendNative(rpc, KEY, TO, new BigDecimal("-1"))).isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> transferService.sendNative(rpc, KEY, "0xbad", BigDecimal.ONE)).isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> transferService.sendErc20(rpc, KEY, TOKEN, TO, BigInteger.ZERO)).isInstanceOf(WalletException.class);
        verify(rpc, never()).sendRawTransaction(anyString());
    }

    @Test
    void computesSafeFeeAndGasBuffer() {
        assertThat(TransferService.maxFee(BigInteger.valueOf(10), BigInteger.valueOf(2))).isEqualTo(BigInteger.valueOf(12));
        assertThat(TransferService.maxFee(null, BigInteger.valueOf(2))).isEqualTo(BigInteger.valueOf(4));
        assertThat(TransferService.withBuffer(BigInteger.valueOf(1_000))).isEqualTo(BigInteger.valueOf(21_000L));
        assertThat(TransferService.withBuffer(BigInteger.valueOf(100_000L))).isEqualTo(BigInteger.valueOf(120_000L));
    }
}
