package io.web3forge.wallet;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.SignatureException;
import org.web3j.crypto.ECKeyPair;
import org.web3j.crypto.Keys;
import org.web3j.crypto.Sign;
import org.web3j.crypto.StructuredDataEncoder;
import org.web3j.utils.Numeric;

/**
 * Off-chain message signing compatible with {@code personal_sign} (EIP-191) and EIP-712 typed data.
 * Signatures are returned as 0x-prefixed 65-byte hex strings (r || s || v, v in {27, 28}).
 */
public final class MessageSigner {

    private MessageSigner() {
    }

    /**
     * Signs a UTF-8 message with the EIP-191 "Ethereum Signed Message" prefix.
     */
    public static String signMessage(String privateKey, String message) {
        if (message == null) {
            throw new WalletException("Message is required");
        }
        ECKeyPair keyPair = WalletService.keyPairFromPrivateKey(privateKey);
        Sign.SignatureData signature = Sign.signPrefixedMessage(message.getBytes(StandardCharsets.UTF_8), keyPair);
        return toHex(signature);
    }

    /**
     * Verifies a {@code personal_sign} signature against an address.
     */
    public static boolean verifyMessage(String address, String message, String signature) {
        try {
            return recoverAddress(message, signature).equalsIgnoreCase(WalletService.normalizeAddress(address));
        } catch (WalletException e) {
            return false;
        }
    }

    /**
     * Recovers the checksummed signer address of a {@code personal_sign} signature.
     */
    public static String recoverAddress(String message, String signature) {
        if (message == null) {
            throw new WalletException("Message is required");
        }
        Sign.SignatureData signatureData = parseSignature(signature);
        try {
            BigInteger publicKey = Sign.signedPrefixedMessageToKey(message.getBytes(StandardCharsets.UTF_8), signatureData);
            return WalletService.toChecksumAddress(Keys.getAddress(publicKey));
        } catch (SignatureException e) {
            throw new WalletException("Invalid signature: " + e.getMessage(), e);
        }
    }

    /**
     * Signs EIP-712 typed data. The JSON must follow the standard shape:
     * {@code {"types":{...},"primaryType":"...","domain":{...},"message":{...}}} and include an
     * {@code EIP712Domain} entry in {@code types}.
     */
    public static String signTypedData(String privateKey, String typedDataJson) {
        if (typedDataJson == null || typedDataJson.isBlank()) {
            throw new WalletException("Typed data JSON is required");
        }
        ECKeyPair keyPair = WalletService.keyPairFromPrivateKey(privateKey);
        try {
            return toHex(Sign.signTypedData(typedDataJson, keyPair));
        } catch (IOException | RuntimeException e) {
            throw new WalletException("Invalid EIP-712 typed data: " + e.getMessage(), e);
        }
    }

    /**
     * Recovers the signer address of an EIP-712 signature.
     */
    public static String recoverTypedDataAddress(String typedDataJson, String signature) {
        if (typedDataJson == null || typedDataJson.isBlank()) {
            throw new WalletException("Typed data JSON is required");
        }
        Sign.SignatureData signatureData = parseSignature(signature);
        try {
            byte[] hash = new StructuredDataEncoder(typedDataJson).hashStructuredData();
            BigInteger publicKey = Sign.signedMessageHashToKey(hash, signatureData);
            return WalletService.toChecksumAddress(Keys.getAddress(publicKey));
        } catch (IOException | SignatureException | RuntimeException e) {
            throw new WalletException("Invalid EIP-712 signature or typed data: " + e.getMessage(), e);
        }
    }

    /**
     * Parses a 65-byte hex signature, normalising {@code v} to 27/28.
     */
    static Sign.SignatureData parseSignature(String signature) {
        if (signature == null || signature.isBlank()) {
            throw new WalletException("Signature is required");
        }
        byte[] bytes;
        try {
            bytes = Numeric.hexStringToByteArray(signature.trim());
        } catch (RuntimeException e) {
            throw new WalletException("Signature is not valid hex");
        }
        if (bytes.length != 65) {
            throw new WalletException("Signature must be 65 bytes but was " + bytes.length);
        }
        byte[] r = new byte[32];
        byte[] s = new byte[32];
        System.arraycopy(bytes, 0, r, 0, 32);
        System.arraycopy(bytes, 32, s, 0, 32);
        int v = bytes[64] & 0xFF;
        if (v < 27) {
            v += 27;
        }
        if (v != 27 && v != 28) {
            throw new WalletException("Signature v value must be 27 or 28 but was " + v);
        }
        return new Sign.SignatureData((byte) v, r, s);
    }

    private static String toHex(Sign.SignatureData signature) {
        byte[] r = signature.getR();
        byte[] s = signature.getS();
        byte[] v = signature.getV();
        byte[] out = new byte[65];
        System.arraycopy(r, 0, out, 0, 32);
        System.arraycopy(s, 0, out, 32, 32);
        out[64] = v[v.length - 1];
        return Numeric.toHexString(out);
    }
}
