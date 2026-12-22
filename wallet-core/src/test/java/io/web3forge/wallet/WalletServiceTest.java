package io.web3forge.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class WalletServiceTest {

    private static final String HARDHAT_KEY = "0xac0974bec39a17e36ba4a6b4d238ff944bacb478cbed5efcae784d7bf4f2ff80";
    private static final String HARDHAT_ADDRESS = "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266";

    @Test
    void derivesChecksummedAddressFromPrivateKey() {
        assertThat(WalletService.privateKeyToAddress(HARDHAT_KEY)).isEqualTo(HARDHAT_ADDRESS);
        // Private keys without 0x prefix and with uppercase hex are accepted.
        assertThat(WalletService.privateKeyToAddress(HARDHAT_KEY.substring(2).toUpperCase())).isEqualTo(HARDHAT_ADDRESS);
    }

    @Test
    void generatesValidRandomPrivateKeys() {
        String a = WalletService.generatePrivateKey();
        String b = WalletService.generatePrivateKey();
        assertThat(a).matches("^0x[0-9a-f]{64}$").isNotEqualTo(b);
        assertThat(WalletService.privateKeyToAddress(a)).matches("^0x[0-9a-fA-F]{40}$");
    }

    @Test
    void rejectsMalformedPrivateKeys() {
        assertThatThrownBy(() -> WalletService.keyPairFromPrivateKey(null)).isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> WalletService.keyPairFromPrivateKey("0x1234")).isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> WalletService.keyPairFromPrivateKey("0x" + "zz".repeat(32)))
                .isInstanceOf(WalletException.class);
        // Zero and curve order are not valid secp256k1 private keys.
        assertThatThrownBy(() -> WalletService.keyPairFromPrivateKey("0x" + "0".repeat(64)))
                .isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> WalletService.keyPairFromPrivateKey(
                "0xfffffffffffffffffffffffffffffffebaaedce6af48a03bbfd25e8cd0364141"))
                .isInstanceOf(WalletException.class)
                .hasMessageContaining("range");
    }

    @Test
    void encryptsAndDecryptsKeystore() {
        String keystore = WalletService.encryptPrivateKey(HARDHAT_KEY, "S3cure-Passphrase!");
        assertThat(keystore).contains("\"crypto\"").contains("\"cipher\"").contains("\"mac\"");

        WalletService.DecryptedWallet wallet = WalletService.decryptKeystore(keystore, "S3cure-Passphrase!");
        assertThat(wallet.address()).isEqualTo(HARDHAT_ADDRESS);
        assertThat(wallet.privateKey()).isEqualTo(HARDHAT_KEY);
    }

    @Test
    void keystoreRejectsWrongPasswordAndWeakPasswords() {
        String keystore = WalletService.encryptPrivateKey(HARDHAT_KEY, "S3cure-Passphrase!");
        assertThatThrownBy(() -> WalletService.decryptKeystore(keystore, "wrong-password"))
                .isInstanceOf(WalletException.class)
                .hasMessageContaining("decrypt");
        assertThatThrownBy(() -> WalletService.decryptKeystore("not-json", "S3cure-Passphrase!"))
                .isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> WalletService.encryptPrivateKey(HARDHAT_KEY, "short"))
                .isInstanceOf(WalletException.class)
                .hasMessageContaining("at least 8");
    }

    @Test
    void validatesAndFormatsAddresses() {
        assertThat(WalletService.toChecksumAddress(HARDHAT_ADDRESS.toLowerCase())).isEqualTo(HARDHAT_ADDRESS);
        assertThat(WalletService.toChecksumAddress(HARDHAT_ADDRESS.substring(2))).isEqualTo(HARDHAT_ADDRESS);
        assertThat(WalletService.isValidAddress(HARDHAT_ADDRESS)).isTrue();
        assertThat(WalletService.isValidAddress(HARDHAT_ADDRESS.toLowerCase())).isTrue();
        // Wrong mixed-case checksum must be rejected.
        assertThat(WalletService.isValidAddress("0xf39fd6e51aad88f6f4ce6ab8827279cfffb92266")).isTrue();
        assertThat(WalletService.isValidAddress("0xF39fd6e51aad88F6F4ce6aB8827279cffFb92266")).isFalse();
        assertThat(WalletService.isValidAddress("0x1234")).isFalse();
        assertThat(WalletService.isValidAddress(null)).isFalse();
        assertThatThrownBy(() -> WalletService.normalizeAddress("0x1234")).isInstanceOf(WalletException.class);
    }
}
