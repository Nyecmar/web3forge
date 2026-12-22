package io.web3forge.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Web3Forge server: Web3 wallet toolkit API, on-chain gateway and crypto exchange matching engine
 * exposed over REST and WebSocket, with a built-in trading terminal.
 */
@SpringBootApplication
public class Web3ForgeApplication {

    public static void main(String[] args) {
        SpringApplication.run(Web3ForgeApplication.class, args);
    }
}
