package io.web3forge.wallet;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.web3j.crypto.Bip32ECKeyPair;
import org.web3j.crypto.ECKeyPair;
import org.web3j.crypto.MnemonicUtils;
import org.web3j.crypto.Keys;
import org.web3j.utils.Numeric;

/**
 * BIP-39 mnemonic generation/validation and BIP-32/BIP-44 hierarchical deterministic derivation
 * for Ethereum-style secp256k1 accounts (default path {@code m/44'/60'/0'/0/{index}}).
 */
public final class HdWalletService {

    public static final String DEFAULT_PATH_PREFIX = "m/44'/60'/0'/0";
    private static final Set<Integer> VALID_WORD_COUNTS = Set.of(12, 15, 18, 21, 24);
    private static final int HARDENED = Bip32ECKeyPair.HARDENED_BIT;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private HdWalletService() {
    }

    public static String generateMnemonic() {
        return generateMnemonic(12);
    }

    /**
     * Generates a fresh BIP-39 mnemonic with the given word count (12, 15, 18, 21 or 24).
     */
    public static String generateMnemonic(int words) {
        if (!VALID_WORD_COUNTS.contains(words)) {
            throw new WalletException("Word count must be one of 12, 15, 18, 21, 24 but was " + words);
        }
        // Entropy bits = words * 32 / 3  =>  bytes = words * 4 / 3
        byte[] entropy = new byte[words * 4 / 3];
        SECURE_RANDOM.nextBytes(entropy);
        return MnemonicUtils.generateMnemonic(entropy);
    }

    public static boolean isValidMnemonic(String mnemonic) {
        if (mnemonic == null || mnemonic.isBlank()) {
            return false;
        }
        try {
            return MnemonicUtils.validateMnemonic(normalizeMnemonic(mnemonic));
        } catch (RuntimeException e) {
            return false;
        }
    }

    public static DerivedAccount derive(String mnemonic, int index) {
        return derive(mnemonic, "", index);
    }

    /**
     * Derives account {@code index} using the standard Ethereum path {@code m/44'/60'/0'/0/index}.
     *
     * @param passphrase optional BIP-39 passphrase (may be empty)
     */
    public static DerivedAccount derive(String mnemonic, String passphrase, int index) {
        if (index < 0) {
            throw new WalletException("Account index must not be negative");
        }
        String path = DEFAULT_PATH_PREFIX + "/" + index;
        return derivePath(mnemonic, passphrase, path, index);
    }

    /**
     * Derives a consecutive range of accounts starting at {@code startIndex}.
     */
    public static List<DerivedAccount> deriveRange(String mnemonic, String passphrase, int startIndex, int count) {
        if (startIndex < 0) {
            throw new WalletException("startIndex must not be negative");
        }
        if (count < 1 || count > 100) {
            throw new WalletException("count must be between 1 and 100");
        }
        List<DerivedAccount> accounts = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            accounts.add(derive(mnemonic, passphrase, startIndex + i));
        }
        return accounts;
    }

    /**
     * Derives an account from an explicit BIP-32 path such as {@code m/44'/60'/0'/0/0}.
     * Hardened segments are marked with a trailing apostrophe ({@code '}) or {@code h}.
     */
    public static DerivedAccount derivePath(String mnemonic, String passphrase, String path) {
        return derivePath(mnemonic, passphrase, path, -1);
    }

    private static DerivedAccount derivePath(String mnemonic, String passphrase, String path, int index) {
        String normalizedMnemonic = requireValidMnemonic(mnemonic);
        int[] segments = parsePath(path);
        byte[] seed = MnemonicUtils.generateSeed(normalizedMnemonic, passphrase == null ? "" : passphrase);
        Bip32ECKeyPair master = Bip32ECKeyPair.generateKeyPair(seed);
        ECKeyPair keyPair = Bip32ECKeyPair.deriveKeyPair(master, segments);
        String address = WalletService.toChecksumAddress(Keys.getAddress(keyPair));
        String privateKey = "0x" + Numeric.toHexStringNoPrefixZeroPadded(keyPair.getPrivateKey(), 64);
        return new DerivedAccount(index, path, address, privateKey);
    }

    private static int[] parsePath(String path) {
        if (path == null || path.isBlank()) {
            throw new WalletException("Derivation path is required");
        }
        String trimmed = path.trim();
        if (!trimmed.equals("m") && !trimmed.equals("M") && !trimmed.startsWith("m/") && !trimmed.startsWith("M/")) {
            throw new WalletException("Derivation path must start with 'm/': " + path);
        }
        String[] parts = trimmed.split("/");
        int[] result = new int[parts.length - 1];
        for (int i = 1; i < parts.length; i++) {
            String part = parts[i];
            boolean hardened = part.endsWith("'") || part.endsWith("h") || part.endsWith("H");
            String digits = hardened ? part.substring(0, part.length() - 1) : part;
            if (digits.isEmpty() || !digits.chars().allMatch(Character::isDigit)) {
                throw new WalletException("Invalid derivation path segment: " + part);
            }
            long value;
            try {
                value = Long.parseLong(digits);
            } catch (NumberFormatException e) {
                throw new WalletException("Invalid derivation path segment: " + part);
            }
            if (value < 0 || value > 0x7FFFFFFFL) {
                throw new WalletException("Derivation path segment out of range: " + part);
            }
            result[i - 1] = hardened ? ((int) value | HARDENED) : (int) value;
        }
        return result;
    }

    static String normalizeMnemonic(String mnemonic) {
        return mnemonic.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    static String requireValidMnemonic(String mnemonic) {
        if (mnemonic == null || mnemonic.isBlank()) {
            throw new WalletException("Mnemonic is required");
        }
        String normalized = normalizeMnemonic(mnemonic);
        if (!MnemonicUtils.validateMnemonic(normalized)) {
            throw new WalletException("Invalid BIP-39 mnemonic or checksum");
        }
        return normalized;
    }
}
