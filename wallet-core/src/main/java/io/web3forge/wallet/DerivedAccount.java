package io.web3forge.wallet;

/**
 * One account derived from an HD wallet.
 *
 * @param index      account index used in the derivation path
 * @param path       full BIP-32 derivation path, e.g. {@code m/44'/60'/0'/0/0}
 * @param address    EIP-55 checksummed address
 * @param privateKey 0x-prefixed 32-byte private key
 */
public record DerivedAccount(int index, String path, String address, String privateKey) {

    @Override
    public String toString() {
        return "DerivedAccount[index=" + index + ", path=" + path + ", address=" + address + "]";
    }
}
