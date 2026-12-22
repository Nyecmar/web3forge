package io.web3forge.server.web;

import io.web3forge.wallet.DerivedAccount;
import io.web3forge.wallet.HdWalletService;
import io.web3forge.wallet.MessageSigner;
import io.web3forge.wallet.SignedTransaction;
import io.web3forge.wallet.TransactionSigner;
import io.web3forge.wallet.WalletException;
import io.web3forge.wallet.WalletService;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Stateless wallet toolkit API: key generation, HD derivation, keystore encryption, message and
 * transaction signing. Secrets submitted to these endpoints are used in memory for the current
 * request only; they are never persisted or logged.
 */
@RestController
@RequestMapping("/api/v1/wallets")
public class WalletController {

    // ------------------------------------------------------------------ wallets

    @PostMapping("/generate")
    public WalletResponse generate(@RequestBody(required = false) GenerateRequest request) {
        GenerateRequest req = request == null ? new GenerateRequest(null, null, null, null) : request;
        int words = req.words() == null ? 12 : req.words();
        int index = req.index() == null ? 0 : req.index();
        String mnemonic = HdWalletService.generateMnemonic(words);
        DerivedAccount account = HdWalletService.derive(mnemonic, nullToEmpty(req.passphrase()), index);
        return toWalletResponse(account, mnemonic, keystoreIfRequested(account.privateKey(), req.password()));
    }

    @PostMapping("/import/mnemonic")
    public WalletResponse importMnemonic(@RequestBody MnemonicImportRequest request) {
        if (request == null) {
            throw new WalletException("Request body is required");
        }
        int index = request.index() == null ? 0 : request.index();
        DerivedAccount account = HdWalletService.derive(request.mnemonic(), nullToEmpty(request.passphrase()), index);
        String normalizedMnemonic = request.mnemonic().trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        return toWalletResponse(account, normalizedMnemonic, keystoreIfRequested(account.privateKey(), request.password()));
    }

    @PostMapping("/import/private-key")
    public WalletResponse importPrivateKey(@RequestBody PrivateKeyRequest request) {
        if (request == null) {
            throw new WalletException("Request body is required");
        }
        String privateKey = WalletService.normalizePrivateKey(request.privateKey());
        String address = WalletService.privateKeyToAddress(privateKey);
        return new WalletResponse(address, "0x" + privateKey, null, null, null,
                keystoreIfRequested("0x" + privateKey, request.password()));
    }

    @PostMapping("/derive")
    public DeriveResponse derive(@RequestBody DeriveRequest request) {
        if (request == null) {
            throw new WalletException("Request body is required");
        }
        int start = request.startIndex() == null ? 0 : request.startIndex();
        int count = request.count() == null ? 5 : request.count();
        boolean includePrivateKeys = Boolean.TRUE.equals(request.includePrivateKeys());
        List<DerivedAccount> derived = HdWalletService.deriveRange(
                request.mnemonic(), nullToEmpty(request.passphrase()), start, count);
        List<DerivedAccountView> accounts = new ArrayList<>(derived.size());
        for (DerivedAccount account : derived) {
            accounts.add(new DerivedAccountView(
                    account.index(), account.path(), account.address(),
                    includePrivateKeys ? account.privateKey() : null));
        }
        return new DeriveResponse(HdWalletService.DEFAULT_PATH_PREFIX, start, accounts);
    }

    // ------------------------------------------------------------------ keystore

    @PostMapping("/keystore/encrypt")
    public WalletResponse encryptKeystore(@RequestBody KeystoreEncryptRequest request) {
        if (request == null) {
            throw new WalletException("Request body is required");
        }
        String privateKey = WalletService.normalizePrivateKey(request.privateKey());
        String keystore = WalletService.encryptPrivateKey(privateKey, request.password());
        return new WalletResponse(WalletService.privateKeyToAddress(privateKey), null, null, null, null, keystore);
    }

    @PostMapping("/keystore/decrypt")
    public DecryptedWalletResponse decryptKeystore(@RequestBody KeystoreDecryptRequest request) {
        if (request == null) {
            throw new WalletException("Request body is required");
        }
        WalletService.DecryptedWallet wallet = WalletService.decryptKeystore(request.keystore(), request.password());
        return new DecryptedWalletResponse(wallet.address(), wallet.privateKey());
    }

    // ------------------------------------------------------------------ signing

    @PostMapping("/sign-message")
    public SignMessageResponse signMessage(@RequestBody SignMessageRequest request) {
        if (request == null) {
            throw new WalletException("Request body is required");
        }
        String signature = MessageSigner.signMessage(request.privateKey(), request.message());
        return new SignMessageResponse(WalletService.privateKeyToAddress(request.privateKey()), request.message(), signature);
    }

    @PostMapping("/verify-message")
    public VerifyMessageResponse verifyMessage(@RequestBody VerifyMessageRequest request) {
        if (request == null) {
            throw new WalletException("Request body is required");
        }
        boolean valid = MessageSigner.verifyMessage(request.address(), request.message(), request.signature());
        String recovered = null;
        try {
            recovered = MessageSigner.recoverAddress(request.message(), request.signature());
        } catch (WalletException ignored) {
            // invalid signatures simply have no recoverable address
        }
        return new VerifyMessageResponse(valid, recovered);
    }

    @PostMapping("/sign-typed-data")
    public SignTypedDataResponse signTypedData(@RequestBody SignTypedDataRequest request) {
        if (request == null) {
            throw new WalletException("Request body is required");
        }
        String signature = MessageSigner.signTypedData(request.privateKey(), request.typedDataJson());
        return new SignTypedDataResponse(WalletService.privateKeyToAddress(request.privateKey()), signature);
    }

    @PostMapping("/sign-transaction")
    public SignTransactionResponse signTransaction(@RequestBody SignTransactionRequest request) {
        if (request == null) {
            throw new WalletException("Request body is required");
        }
        if (request.chainId() == null || request.chainId() <= 0) {
            throw new WalletException("chainId must be a positive number");
        }
        BigInteger nonce = requiredInteger(request.nonce(), "nonce");
        BigInteger gasLimit = requiredInteger(request.gasLimit(), "gasLimit");
        BigInteger value = optionalInteger(request.value(), "value", BigInteger.ZERO);
        String type = request.type() == null || request.type().isBlank()
                ? TransactionSigner.TYPE_EIP1559
                : request.type().trim().toLowerCase(Locale.ROOT);

        SignedTransaction signed;
        if (TransactionSigner.TYPE_LEGACY.equals(type)) {
            BigInteger gasPrice = requiredInteger(request.gasPrice(), "gasPrice");
            signed = TransactionSigner.signLegacy(
                    request.privateKey(), request.chainId(), nonce, gasPrice, gasLimit, request.to(), value, request.data());
        } else if (TransactionSigner.TYPE_EIP1559.equals(type)) {
            BigInteger maxPriorityFeePerGas = requiredInteger(request.maxPriorityFeePerGas(), "maxPriorityFeePerGas");
            BigInteger maxFeePerGas = requiredInteger(request.maxFeePerGas(), "maxFeePerGas");
            signed = TransactionSigner.signEip1559(
                    request.privateKey(), request.chainId(), nonce, maxPriorityFeePerGas, maxFeePerGas, gasLimit,
                    request.to(), value, request.data());
        } else {
            throw new WalletException("Unsupported transaction type '" + request.type() + "' (use 'eip1559' or 'legacy')");
        }
        return new SignTransactionResponse(
                signed.rawTransaction(), signed.txHash(), signed.from(), signed.to(), signed.type(),
                signed.chainId(), signed.nonce().toString());
    }

    // ------------------------------------------------------------------ validation

    @GetMapping("/validate/address/{address}")
    public AddressValidationResponse validateAddress(@PathVariable String address) {
        boolean valid = WalletService.isValidAddress(address);
        String checksum = null;
        if (valid) {
            checksum = WalletService.toChecksumAddress(address);
        }
        return new AddressValidationResponse(valid, checksum);
    }

    @PostMapping("/validate/mnemonic")
    public MnemonicValidationResponse validateMnemonic(@RequestBody MnemonicValidationRequest request) {
        String mnemonic = request == null ? null : request.mnemonic();
        boolean valid = HdWalletService.isValidMnemonic(mnemonic);
        int words = valid ? mnemonic.trim().split("\\s+").length : 0;
        return new MnemonicValidationResponse(valid, words);
    }

    // ------------------------------------------------------------------ helpers

    private static WalletResponse toWalletResponse(DerivedAccount account, String mnemonic, String keystore) {
        return new WalletResponse(account.address(), account.privateKey(), mnemonic, account.path(), account.index(), keystore);
    }

    private static String keystoreIfRequested(String privateKey, String password) {
        if (password == null || password.isEmpty()) {
            return null;
        }
        return WalletService.encryptPrivateKey(privateKey, password);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static BigInteger requiredInteger(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new WalletException(field + " is required");
        }
        return parseNonNegativeInteger(value, field);
    }

    private static BigInteger optionalInteger(String value, String field, BigInteger defaultValue) {
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        return parseNonNegativeInteger(value, field);
    }

    private static BigInteger parseNonNegativeInteger(String value, String field) {
        try {
            BigInteger parsed = new BigInteger(value.trim());
            if (parsed.signum() < 0) {
                throw new WalletException(field + " must not be negative");
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new WalletException(field + " must be a base-10 integer: " + value);
        }
    }

    // ------------------------------------------------------------------ request / response DTOs

    public record GenerateRequest(Integer words, String passphrase, Integer index, String password) {
    }

    public record MnemonicImportRequest(String mnemonic, String passphrase, Integer index, String password) {
    }

    public record PrivateKeyRequest(String privateKey, String password) {
    }

    public record DeriveRequest(String mnemonic, String passphrase, Integer startIndex, Integer count, Boolean includePrivateKeys) {
    }

    public record KeystoreEncryptRequest(String privateKey, String password) {
    }

    public record KeystoreDecryptRequest(String keystore, String password) {
    }

    public record SignMessageRequest(String privateKey, String message) {
    }

    public record VerifyMessageRequest(String address, String message, String signature) {
    }

    public record SignTypedDataRequest(String privateKey, String typedDataJson) {
    }

    public record SignTransactionRequest(
            String privateKey,
            String type,
            Long chainId,
            String nonce,
            String gasPrice,
            String maxPriorityFeePerGas,
            String maxFeePerGas,
            String gasLimit,
            String to,
            String value,
            String data) {
    }

    public record WalletResponse(
            String address,
            String privateKey,
            String mnemonic,
            String derivationPath,
            Integer index,
            String keystore) {
    }

    public record DerivedAccountView(int index, String path, String address, String privateKey) {
    }

    public record DeriveResponse(String pathPrefix, int startIndex, List<DerivedAccountView> accounts) {
    }

    public record DecryptedWalletResponse(String address, String privateKey) {
    }

    public record SignMessageResponse(String address, String message, String signature) {
    }

    public record VerifyMessageResponse(boolean valid, String recoveredAddress) {
    }

    public record SignTypedDataResponse(String address, String signature) {
    }

    public record SignTransactionResponse(
            String rawTransaction,
            String txHash,
            String from,
            String to,
            String type,
            long chainId,
            String nonce) {
    }

    public record AddressValidationResponse(boolean valid, String checksumAddress) {
    }

    public record MnemonicValidationRequest(String mnemonic) {
    }

    public record MnemonicValidationResponse(boolean valid, int wordCount) {
    }
}
