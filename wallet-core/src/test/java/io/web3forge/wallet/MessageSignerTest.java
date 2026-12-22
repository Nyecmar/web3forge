package io.web3forge.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class MessageSignerTest {

    private static final String KEY = "0xac0974bec39a17e36ba4a6b4d238ff944bacb478cbed5efcae784d7bf4f2ff80";
    private static final String ADDRESS = "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266";

    @Test
    void signsAndRecoversPersonalMessage() {
        String message = "Hello Web3Forge 你好";
        String signature = MessageSigner.signMessage(KEY, message);

        assertThat(signature).matches("^0x[0-9a-f]{130}$");
        assertThat(MessageSigner.recoverAddress(message, signature)).isEqualTo(ADDRESS);
        assertThat(MessageSigner.verifyMessage(ADDRESS, message, signature)).isTrue();
        assertThat(MessageSigner.verifyMessage(ADDRESS.toLowerCase(), message, signature)).isTrue();
    }

    @Test
    void verificationFailsForTamperedMessageOrSignature() {
        String message = "sign me";
        String signature = MessageSigner.signMessage(KEY, message);

        assertThat(MessageSigner.verifyMessage(ADDRESS, message + "!", signature)).isFalse();
        assertThat(MessageSigner.verifyMessage("0x70997970C51812dc3A010C7d01b50e0d17dc79C8", message, signature)).isFalse();

        char last = signature.charAt(signature.length() - 1);
        String tampered = signature.substring(0, signature.length() - 1) + (last == '0' ? '1' : '0');
        assertThat(MessageSigner.verifyMessage(ADDRESS, message, tampered)).isFalse();
    }

    @Test
    void acceptsCompactVValues() {
        String signature = MessageSigner.signMessage(KEY, "v test");
        // Normalise v from 27/28 to 0/1 and make sure recovery still works.
        byte[] bytes = org.web3j.utils.Numeric.hexStringToByteArray(signature);
        bytes[64] = (byte) (bytes[64] - 27);
        String compact = org.web3j.utils.Numeric.toHexString(bytes);
        assertThat(MessageSigner.recoverAddress("v test", compact)).isEqualTo(ADDRESS);
    }

    @Test
    void rejectsMalformedSignatures() {
        assertThatThrownBy(() -> MessageSigner.recoverAddress("hi", "0x1234")).isInstanceOf(WalletException.class);
        assertThatThrownBy(() -> MessageSigner.signMessage(KEY, null)).isInstanceOf(WalletException.class);
    }

    @Test
    void signsAndRecoversEip712TypedData() {
        String typedData = """
                {
                  "types": {
                    "EIP712Domain": [
                      {"name": "name", "type": "string"},
                      {"name": "version", "type": "string"},
                      {"name": "chainId", "type": "uint256"},
                      {"name": "verifyingContract", "type": "address"}
                    ],
                    "Person": [
                      {"name": "name", "type": "string"},
                      {"name": "wallet", "type": "address"}
                    ],
                    "Mail": [
                      {"name": "from", "type": "Person"},
                      {"name": "to", "type": "Person"},
                      {"name": "contents", "type": "string"}
                    ]
                  },
                  "primaryType": "Mail",
                  "domain": {
                    "name": "Ether Mail",
                    "version": "1",
                    "chainId": 1,
                    "verifyingContract": "0xCcCCccccCCCCcCCCCCCcCcCccCcCCCcCcccccccC"
                  },
                  "message": {
                    "from": {"name": "Cow", "wallet": "0xCD2a3d9F938E13CD947Ec05AbC7FE734Df8DD826"},
                    "to": {"name": "Bob", "wallet": "0xbBbBBBBbbBBBbbbBbbBbbbbBBbBbbbbBbBbbBBbB"},
                    "contents": "Hello, Bob!"
                  }
                }
                """;
        String signature = MessageSigner.signTypedData(KEY, typedData);
        assertThat(signature).matches("^0x[0-9a-f]{130}$");
        assertThat(MessageSigner.recoverTypedDataAddress(typedData, signature)).isEqualTo(ADDRESS);

        String other = typedData.replace("Hello, Bob!", "Hello, Alice!");
        assertThat(MessageSigner.recoverTypedDataAddress(other, signature)).isNotEqualTo(ADDRESS);
        assertThatThrownBy(() -> MessageSigner.signTypedData(KEY, "{not json}")).isInstanceOf(WalletException.class);
    }
}
