package io.web3forge.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HdWalletServiceTest {

    /** Well-known test mnemonic used by Hardhat / Anvil local networks. */
    static final String HARDHAT_MNEMONIC = "test test test test test test test test test test test junk";

    @Test
    void derivesKnownHardhatAccounts() {
        DerivedAccount first = HdWalletService.derive(HARDHAT_MNEMONIC, 0);
        assertThat(first.address()).isEqualTo("0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266");
        assertThat(first.privateKey()).isEqualTo("0xac0974bec39a17e36ba4a6b4d238ff944bacb478cbed5efcae784d7bf4f2ff80");
        assertThat(first.path()).isEqualTo("m/44'/60'/0'/0/0");

        DerivedAccount second = HdWalletService.derive(HARDHAT_MNEMONIC, 1);
        assertThat(second.address()).isEqualTo("0x70997970C51812dc3A010C7d01b50e0d17dc79C8");
        assertThat(second.privateKey()).isEqualTo("0x59c6995e998f97a5a0044966f0945389dc9e86dae88c7a8412f4603b6b78690d");
        assertThat(second.path()).isEqualTo("m/44'/60'/0'/0/1");
    }

    @Test
    void deriveIsDeterministicAndNormalisesWhitespace() {
        DerivedAccount a = HdWalletService.derive(HARDHAT_MNEMONIC, 3);
        DerivedAccount b = HdWalletService.derive("  TEST   test test test test test test test test test test junk ", 3);
        assertThat(a).isEqualTo(b);
    }

    @Test
    void generateMnemonicProducesUniqueValidPhrases() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 20; i++) {
            String mnemonic = HdWalletService.generateMnemonic();
            assertThat(mnemonic.split(" ")).hasSize(12);
            assertThat(HdWalletService.isValidMnemonic(mnemonic)).isTrue();
            assertThat(seen.add(mnemonic)).isTrue();
        }
    }

    @Test
    void generatesAllSupportedWordCounts() {
        for (int words : List.of(12, 15, 18, 21, 24)) {
            String mnemonic = HdWalletService.generateMnemonic(words);
            assertThat(mnemonic.split(" ")).hasSize(words);
            assertThat(HdWalletService.isValidMnemonic(mnemonic)).isTrue();
        }
        assertThatThrownBy(() -> HdWalletService.generateMnemonic(13))
                .isInstanceOf(WalletException.class)
                .hasMessageContaining("Word count");
    }

    @Test
    void rejectsInvalidMnemonics() {
        assertThat(HdWalletService.isValidMnemonic(null)).isFalse();
        assertThat(HdWalletService.isValidMnemonic("")).isFalse();
        assertThat(HdWalletService.isValidMnemonic("test test test test test test test test test test test test")).isFalse();
        assertThat(HdWalletService.isValidMnemonic("not a real mnemonic phrase at all")).isFalse();
        assertThatThrownBy(() -> HdWalletService.derive("test test test test test test test test test test test test", 0))
                .isInstanceOf(WalletException.class);
    }

    @Test
    void passphraseChangesDerivedAddress() {
        DerivedAccount withoutPassphrase = HdWalletService.derive(HARDHAT_MNEMONIC, "", 0);
        DerivedAccount withPassphrase = HdWalletService.derive(HARDHAT_MNEMONIC, "web3forge", 0);
        assertThat(withPassphrase.address()).isNotEqualTo(withoutPassphrase.address());
        assertThat(HdWalletService.derive(HARDHAT_MNEMONIC, "web3forge", 0)).isEqualTo(withPassphrase);
    }

    @Test
    void derivesFromExplicitPathAndRange() {
        DerivedAccount byPath = HdWalletService.derivePath(HARDHAT_MNEMONIC, "", "m/44'/60'/0'/0/2");
        assertThat(byPath.address()).isEqualTo(HdWalletService.derive(HARDHAT_MNEMONIC, 2).address());

        List<DerivedAccount> range = HdWalletService.deriveRange(HARDHAT_MNEMONIC, "", 5, 3);
        assertThat(range).extracting(DerivedAccount::index).containsExactly(5, 6, 7);
        assertThat(range.get(0).address()).isEqualTo(HdWalletService.derive(HARDHAT_MNEMONIC, 5).address());
    }

    @Test
    void rejectsMalformedPathsAndIndexes() {
        assertThatThrownBy(() -> HdWalletService.derive(HARDHAT_MNEMONIC, -1)).isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> HdWalletService.derivePath(HARDHAT_MNEMONIC, "", "44'/60'/0'"))
                .isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> HdWalletService.derivePath(HARDHAT_MNEMONIC, "", "m/44'/abc/0"))
                .isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> HdWalletService.deriveRange(HARDHAT_MNEMONIC, "", 0, 0))
                .isInstanceOf(WalletException.class);
    }
}
