package io.web3forge.wallet;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Comparator;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.web3j.crypto.Credentials;
import org.web3j.crypto.ECKeyPair;
import org.web3j.crypto.Keys;
import org.web3j.crypto.Sign;
import org.web3j.crypto.WalletUtils;
import org.web3j.crypto.exception.CipherException;
import org.web3j.utils.Numeric;

/**
 * Key and keystore helpers: private key validation, address formatting and Web3 Secret Storage
 * (keystore V3, scrypt) encryption/decryption.
 */
public final class WalletService {

    public static final int MIN_PASSWORD_LENGTH = 8;
    private static final Pattern HEX_40 = Pattern.compile("^[0-9a-f]{40}$");
    private static final Pattern HEX_64 = Pattern.compile("^[0-9a-f]{64}$");
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private WalletService() {
    }

    /**
     * Result of decrypting a keystore. Callers must treat {@code privateKey} as highly sensitive.
     */
    public record DecryptedWallet(String address, String privateKey) {
        @Override
        public String toString() {
            return "DecryptedWallet[address=" + address + ", privateKey=***]";
        }
    }

    /**
     * Generates a brand new random private key.
     */
    public static String generatePrivateKey() {
        while (true) {
            BigInteger candidate = new BigInteger(256, SECURE_RANDOM);
            if (candidate.signum() > 0 && candidate.compareTo(Sign.CURVE_PARAMS.getN()) < 0) {
                return "0x" + Numeric.toHexStringNoPrefixZeroPadded(candidate, 64);
            }
        }
    }

    /**
     * Encrypts a private key into a Web3 Secret Storage (V3) JSON keystore using scrypt.
     *
     * @throws WalletException if the private key or password is invalid
     */
    public static String encryptPrivateKey(String privateKey, String password) {
        requireStrongEnoughPassword(password);
        ECKeyPair keyPair = keyPairFromPrivateKey(privateKey);
        Path tempDir = null;
        try {
            tempDir = Files.createTempDirectory("web3forge-keystore-");
            String fileName = WalletUtils.generateWalletFile(password, keyPair, tempDir.toFile(), true);
            return Files.readString(tempDir.resolve(fileName), StandardCharsets.UTF_8);
        } catch (IOException | CipherException e) {
            throw new WalletException("Failed to encrypt keystore: " + e.getMessage(), e);
        } finally {
            deleteQuietly(tempDir);
        }
    }

    /**
     * Decrypts a Web3 Secret Storage (V3) JSON keystore.
     *
     * @throws WalletException if the keystore is malformed or the password is wrong
     */
    public static DecryptedWallet decryptKeystore(String keystoreJson, String password) {
        if (keystoreJson == null || keystoreJson.isBlank()) {
            throw new WalletException("Keystore JSON is required");
        }
        if (password == null || password.isEmpty()) {
            throw new WalletException("Password is required");
        }
        try {
            Credentials credentials = WalletUtils.loadJsonCredentials(password, keystoreJson);
            return new DecryptedWallet(
                    toChecksumAddress(credentials.getAddress()),
                    toPrivateKeyHex(credentials.getEcKeyPair()));
        } catch (IOException | CipherException e) {
            throw new WalletException("Unable to decrypt keystore (wrong password or corrupted JSON)", e);
        }
    }

    /**
     * Converts a private key into an {@link ECKeyPair} after strict validation.
     */
    public static ECKeyPair keyPairFromPrivateKey(String privateKey) {
        String hex = normalizePrivateKey(privateKey);
        BigInteger priv = new BigInteger(hex, 16);
        if (priv.signum() <= 0 || priv.compareTo(Sign.CURVE_PARAMS.getN()) >= 0) {
            throw new WalletException("Private key is out of the secp256k1 range");
        }
        return new ECKeyPair(priv, Sign.publicKeyFromPrivate(priv));
    }

    /**
     * Returns the EIP-55 checksummed address for a private key.
     */
    public static String privateKeyToAddress(String privateKey) {
        return toChecksumAddress(Keys.getAddress(keyPairFromPrivateKey(privateKey)));
    }

    /**
     * Validates and returns the private key as 0x-prefixed lowercase hex.
     */
    public static String normalizePrivateKey(String privateKey) {
        if (privateKey == null || privateKey.isBlank()) {
            throw new WalletException("Private key is required");
        }
        String hex = Numeric.cleanHexPrefix(privateKey.trim()).toLowerCase(Locale.ROOT);
        if (!HEX_64.matcher(hex).matches()) {
            throw new WalletException("Private key must be 32 bytes (64 hex characters)");
        }
        return hex;
    }

    /**
     * Validates an address and returns it as 0x-prefixed lowercase hex.
     */
    public static String normalizeAddress(String address) {
        if (address == null || address.isBlank()) {
            throw new WalletException("Address is required");
        }
        String hex = Numeric.cleanHexPrefix(address.trim()).toLowerCase(Locale.ROOT);
        if (!HEX_40.matcher(hex).matches()) {
            throw new WalletException("Invalid Ethereum address: " + address);
        }
        return "0x" + hex;
    }

    public static boolean isValidAddress(String address) {
        if (address == null) {
            return false;
        }
        String hex = Numeric.cleanHexPrefix(address.trim());
        if (!HEX_40.matcher(hex.toLowerCase(Locale.ROOT)).matches()) {
            return false;
        }
        // Mixed-case addresses must carry a valid EIP-55 checksum.
        boolean hasUpper = !hex.equals(hex.toLowerCase(Locale.ROOT));
        boolean hasLower = !hex.equals(hex.toUpperCase(Locale.ROOT));
        if (hasUpper && hasLower) {
            return Keys.toChecksumAddress("0x" + hex.toLowerCase(Locale.ROOT))
                    .substring(2)
                    .equals(hex);
        }
        return true;
    }

    /**
     * Returns the EIP-55 checksummed representation of an address.
     */
    public static String toChecksumAddress(String address) {
        String normalized = normalizeAddress(address);
        return Keys.toChecksumAddress(normalized);
    }

    static String toPrivateKeyHex(ECKeyPair keyPair) {
        return "0x" + Numeric.toHexStringNoPrefixZeroPadded(keyPair.getPrivateKey(), 64);
    }

    private static void requireStrongEnoughPassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            throw new WalletException("Keystore password must be at least " + MIN_PASSWORD_LENGTH + " characters");
        }
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // best effort cleanup of temporary keystore files
                }
            });
        } catch (IOException ignored) {
            // best effort cleanup
        }
    }
}
