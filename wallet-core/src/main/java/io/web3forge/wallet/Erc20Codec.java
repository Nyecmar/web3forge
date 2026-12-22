package io.web3forge.wallet;

import java.math.BigInteger;
import java.util.List;
import org.web3j.abi.FunctionEncoder;
import org.web3j.abi.FunctionReturnDecoder;
import org.web3j.abi.TypeReference;
import org.web3j.abi.datatypes.Address;
import org.web3j.abi.datatypes.Function;
import org.web3j.abi.datatypes.Type;
import org.web3j.abi.datatypes.Utf8String;
import org.web3j.abi.datatypes.generated.Uint256;

/**
 * Minimal ERC-20 ABI codec: builds {@code eth_call}/{@code transfer} calldata and decodes
 * common return values without generating contract wrappers.
 */
public final class Erc20Codec {

    private Erc20Codec() {
    }

    public static String encodeBalanceOf(String owner) {
        return encode("balanceOf", List.of(new Address(WalletService.normalizeAddress(owner))));
    }

    public static String encodeTransfer(String to, BigInteger amount) {
        return encode("transfer", List.of(
                new Address(WalletService.normalizeAddress(to)),
                new Uint256(requireNonNegative(amount, "amount"))));
    }

    public static String encodeTransferFrom(String from, String to, BigInteger amount) {
        return encode("transferFrom", List.of(
                new Address(WalletService.normalizeAddress(from)),
                new Address(WalletService.normalizeAddress(to)),
                new Uint256(requireNonNegative(amount, "amount"))));
    }

    public static String encodeApprove(String spender, BigInteger amount) {
        return encode("approve", List.of(
                new Address(WalletService.normalizeAddress(spender)),
                new Uint256(requireNonNegative(amount, "amount"))));
    }

    public static String encodeAllowance(String owner, String spender) {
        return encode("allowance", List.of(
                new Address(WalletService.normalizeAddress(owner)),
                new Address(WalletService.normalizeAddress(spender))));
    }

    public static String encodeDecimals() {
        return encode("decimals", List.of());
    }

    public static String encodeSymbol() {
        return encode("symbol", List.of());
    }

    public static String encodeName() {
        return encode("name", List.of());
    }

    public static String encodeTotalSupply() {
        return encode("totalSupply", List.of());
    }

    public static BigInteger decodeUint256(String returnData) {
        Type<?> value = decodeSingle(returnData, new TypeReference<Uint256>() {
        });
        return (BigInteger) value.getValue();
    }

    public static String decodeAddress(String returnData) {
        Type<?> value = decodeSingle(returnData, new TypeReference<Address>() {
        });
        return WalletService.toChecksumAddress(String.valueOf(value.getValue()));
    }

    public static String decodeString(String returnData) {
        Type<?> value = decodeSingle(returnData, new TypeReference<Utf8String>() {
        });
        return String.valueOf(value.getValue());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Type<?> decodeSingle(String returnData, TypeReference<?> typeReference) {
        if (returnData == null || returnData.isBlank() || "0x".equals(returnData.trim())) {
            throw new WalletException("Empty ABI return data");
        }
        List<Type> decoded;
        try {
            // web3j exposes List<TypeReference<Type>>; a single typed reference is safe here.
            decoded = FunctionReturnDecoder.decode(returnData.trim(), (List) List.of(typeReference));
        } catch (RuntimeException e) {
            throw new WalletException("Unable to decode ABI return data: " + e.getMessage(), e);
        }
        if (decoded.isEmpty()) {
            throw new WalletException("ABI return data does not match the expected type");
        }
        return decoded.get(0);
    }

    private static String encode(String functionName, List<Type> inputs) {
        return FunctionEncoder.encode(new Function(functionName, inputs, List.of()));
    }

    private static BigInteger requireNonNegative(BigInteger amount, String field) {
        if (amount == null || amount.signum() < 0) {
            throw new WalletException(field + " must not be null or negative");
        }
        return amount;
    }
}
