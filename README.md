# Web3Forge

**Java Web3 钱包工具库 + 撮合交易引擎 + 实时交易终端** —— 一个可本地一键运行、可嵌入、可扩展的开源 Web3 全栈示例项目。

> 纯 Java 21 实现。`wallet-core` 覆盖助记词 / HD 派生 / 签名 / 交易签名 / ERC-20 / JSON-RPC；`matching-engine` 是价格-时间优先的中央限价订单簿（CLOB）；`server` 基于 Spring Boot 提供 REST + WebSocket + 内置网页交易终端。

[![CI](https://github.com/Nyecmar/web3forge/actions/workflows/ci.yml/badge.svg)](https://github.com/Nyecmar/web3forge/actions/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-21-orange)](https://adoptium.net/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5.16-6DB33F)](https://spring.io/projects/spring-boot)
[![web3j](https://img.shields.io/badge/web3j-4.12.3-blue)](https://github.com/hyperledger/web3j)
[![License: MIT](https://img.shields.io/badge/License-MIT-green.svg)](LICENSE)

---

## ✨ 功能总览

### 🔐 钱包核心（`wallet-core`）

| 能力 | 说明 |
| --- | --- |
| BIP-39 助记词 | 生成 12/15/18/21/24 词助记词，校验合法性 |
| BIP-32 / BIP-44 HD 派生 | 默认路径 `m/44'/60'/0'/0/{index}`，支持 passphrase、自定义路径、区间批量派生 |
| 私钥 / 地址 | 随机私钥、私钥→地址、EIP-55 校验和地址、地址合法性校验（混合大小写强制校验和） |
| Keystore V3 | scrypt 加密导出 / 密码解密（兼容 geth / MetaMask / ethers） |
| 消息签名 | EIP-191 `personal_sign` 签名、恢复地址、验签 |
| 结构化数据签名 | EIP-712 `signTypedData` 签名与地址恢复 |
| 交易签名 | EIP-1559（type 2）与 Legacy（EIP-155）本地签名，keccak256 计算 txHash |
| ERC-20 编解码 | `balanceOf` / `transfer` / `transferFrom` / `approve` / `allowance` / `decimals` / `symbol` / `name` / `totalSupply` 的 ABI 编解码 |
| 单位换算 | wei / gwei / ether / 任意 decimals 的 `BigDecimal` ↔ `BigInteger` 精确换算 |
| JSON-RPC 客户端 | chainId、区块高度、余额、nonce、gasPrice、baseFee、estimateGas、广播交易、交易回执、`eth_call`、ERC-20 查询 |
| 一键转账服务 | EIP-1559 原生币 / ERC-20 转账：自动取 nonce、估 gas（1.2 倍缓冲）、建议小费与 maxFee |

### 📈 撮合引擎（`matching-engine`）

- **价格-时间优先**中央限价订单簿（`TreeMap` 价位 + `LinkedHashSet` FIFO 队列）
- 订单类型：`LIMIT`、`MARKET`
- 有效期策略：`GTC`、`IOC`、`FOK`、`POST_ONLY`
- 自成交保护（STP）：`NONE`、`CANCEL_TAKER`（默认）
- Maker 价成交，taker 享受价格改善；FOK 预检查流动性；POST_ONLY 跨界直接拒绝
- 撤单、改单（撤单 + 重新报单，失去时间优先）、订单查询、深度快照（可配置档数）
- 账户模型：`available` / `frozen` 分桶，下单冻结（含手续费与缓冲）、成交结算、撤单释放、手续费归集到 `EXCHANGE_FEES` 账户
- 市场规则校验：最小数量、最小名义价值、价格 / 数量小数位、未知交易对
- 市场统计：高 / 低 / 开 / 收、成交量、成交额、成交笔数；最近成交带（每市场最多 5000 条）
- 并发安全：每交易对独立锁 + 交易所级别可重入锁，资产总量守恒
- 事件监听：`onTrade` / `onOrderUpdate` / `onBookUpdate`

### 🌐 服务与前端（`server`）

- REST API：`/api/v1/wallets/*`、`/api/v1/chain/{network}/*`、`/api/v1/exchange/*`（完整清单见 [docs/API.md](docs/API.md)）
- WebSocket：`/ws/exchange`，订阅后实时推送盘口快照、盘口增量、成交回报
- 内置演示做市商：启动时为 `demo-mm` 播撒 3 个市场各 6 档双边盘口，打开页面即可看到真实可撮合的深度
- 内置单页交易终端（原生 HTML/CSS/JS，零构建、零依赖）：交易终端 + 钱包工具两视图
- 统一的错误响应：`{"code": "...", "message": "...", "timestamp": ...}`
- 已配置 4 条链的公共 RPC：`ethereum`、`sepolia`、`polygon`、`bsc`（可在 `application.yml` 中替换为自己的节点）

---

## 🏗️ 架构

```
web3forge/
├── pom.xml                     # Maven 多模块父 POM（Java 21 / Spring Boot 3.5.16 / web3j 4.12.3）
├── wallet-core/                # ① 钱包核心库（无 Spring 依赖，可直接作为 SDK 引入）
│   └── io.web3forge.wallet
│       ├── HdWalletService      BIP-39 助记词 + BIP-32/44 派生
│       ├── WalletService        私钥 / 地址 / EIP-55 / Keystore V3
│       ├── MessageSigner        EIP-191 / EIP-712 签名与恢复
│       ├── TransactionSigner    EIP-1559 / Legacy 交易签名
│       ├── Erc20Codec           ERC-20 ABI 编解码
│       ├── UnitConverter        wei / gwei / ether 精确换算
│       ├── RpcClient            JSON-RPC 封装（web3j HttpService）
│       └── TransferService      原生币 / ERC-20 一键转账
├── matching-engine/            # ② 撮合引擎（无 Spring 依赖，可嵌入任何 Java 应用）
│   └── io.web3forge.exchange
│       ├── model/               Side / OrderType / TimeInForce / OrderStatus / StpMode / Trade / ...
│       ├── engine/              OrderBook / MatchingEngine / Order / ExchangeListener
│       └── service/             ExchangeService / Account
└── server/                     # ③ Spring Boot 服务端 + 前端终端
    └── io.web3forge.server
        ├── web/                 WalletController / ChainController / ExchangeController
        ├── ws/                  ExchangeWebSocketHandler
        ├── service/             ChainService（按网络懒加载 RpcClient）
        ├── demo/                DemoLiquidityInitializer（演示做市商）
        └── resources/static/    index.html / css/app.css / js/app.js
```

数据流：

```
 浏览器终端 ──REST──▶ ExchangeController ──▶ ExchangeService ──▶ MatchingEngine ──▶ OrderBook
     ▲                                            │  ▲                 │
     └────────WebSocket◀── ExchangeWebSocketHandler◀──┴── ExchangeListener（成交 / 订单 / 盘口）
 浏览器终端 ──REST──▶ WalletController ──▶ wallet-core（本地签名，不接触网络）
 浏览器终端 ──REST──▶ ChainController  ──▶ RpcClient ──▶ 公共 / 私有 EVM RPC 节点
```

---

## 🚀 快速开始

### 环境要求

- JDK 21+（`java -version` 确认）
- Maven 3.9+（或使用项目自带 `mvnw`，如有）

### 1. 构建与测试

```bash
git clone https://github.com/Nyecmar/web3forge.git
cd web3forge
mvn clean verify
```

### 2. 启动服务

```bash
mvn -pl server -am spring-boot:run
# 或者使用已打包的 fat jar
java -jar server/target/web3forge-server.jar
```

启动后访问 **http://localhost:8080** 即可打开交易终端。默认端口 8080，可用 `--server.port=9090` 覆盖。

### 3. 一分钟体验撮合交易

打开页面后会自动获得一个本地账户 ID（保存在浏览器 localStorage），点击 **「领取测试币」** 即可获得 `USDT / ETH / BTC / SOL` 演示资金，然后：

1. 左侧选择交易对（`BTC-USDT` / `ETH-USDT` / `SOL-USDT`），查看实时盘口与成交
2. 在右侧下单面板选择限价 / 市价、买入 / 卖出、GTC / IOC / FOK / POST_ONLY，提交订单
3. 盘口、成交带、账户余额、当前委托通过 WebSocket 实时刷新

命令行等价体验：

```bash
# 领取测试币
curl -X POST http://localhost:8080/api/v1/exchange/faucet \
  -H 'Content-Type: application/json' \
  -d '{"userId":"alice","asset":"USDT","amount":100000}'
curl -X POST http://localhost:8080/api/v1/exchange/faucet \
  -H 'Content-Type: application/json' \
  -d '{"userId":"alice","asset":"ETH","amount":10}'

# 限价买入 0.5 ETH @ 3005（对手方为演示做市商，成交价取 maker 价 3003）
curl -X POST http://localhost:8080/api/v1/exchange/orders \
  -H 'Content-Type: application/json' \
  -d '{"userId":"alice","symbol":"ETH-USDT","side":"BUY","type":"LIMIT","timeInForce":"GTC","price":3005,"quantity":0.5}'

# 查看账户与盘口
curl http://localhost:8080/api/v1/exchange/accounts/alice
curl 'http://localhost:8080/api/v1/exchange/orderbook/ETH-USDT?depth=5'
```

### 4. 钱包功能示例

```bash
# 生成新钱包（助记词 + 私钥 + 地址）
curl -X POST http://localhost:8080/api/v1/wallets/generate

# 从助记词派生前 5 个账户
curl -X POST http://localhost:8080/api/v1/wallets/derive \
  -H 'Content-Type: application/json' \
  -d '{"mnemonic":"test test test test test test test test test test test junk","startIndex":0,"count":5,"includePrivateKeys":true}'

# EIP-191 签名
curl -X POST http://localhost:8080/api/v1/wallets/sign-message \
  -H 'Content-Type: application/json' \
  -d '{"privateKey":"0xac0974bec39a17e36ba4a6b4d238ff944bacb478cbed5efcae784d7bf4f2ff80","message":"hello web3forge"}'

# 本地签名一笔 EIP-1559 交易（不广播）
curl -X POST http://localhost:8080/api/v1/wallets/sign-transaction \
  -H 'Content-Type: application/json' \
  -d '{"privateKey":"0xac0974bec39a17e36ba4a6b4d238ff944bacb478cbed5efcae784d7bf4f2ff80","type":"eip1559","chainId":11155111,"nonce":0,"maxPriorityFeePerGas":"1000000000","maxFeePerGas":"20000000000","gasLimit":21000,"to":"0x70997970C51812dc3A010C7d01b50e0d17dc79C8","value":"1000000000000000"}'

# 查询 Sepolia 链状态 / 余额
curl http://localhost:8080/api/v1/chain/sepolia/status
curl http://localhost:8080/api/v1/chain/sepolia/balance/0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266
```

> 上面示例中出现的私钥 / 助记词均为公开测试向量（Hardhat 默认账户 #0），**切勿向真实资产地址转入资金**。

### 5. 作为 SDK 使用

`wallet-core` 与 `matching-engine` 不依赖 Spring，可直接作为依赖引入：

```xml
<dependency>
    <groupId>io.web3forge</groupId>
    <artifactId>wallet-core</artifactId>
    <version>1.0.0</version>
</dependency>
<dependency>
    <groupId>io.web3forge</groupId>
    <artifactId>matching-engine</artifactId>
    <version>1.0.0</version>
</dependency>
```

```java
// 生成钱包并从助记词派生
String mnemonic = HdWalletService.generateMnemonic();            // 12 词
DerivedAccount acct = HdWalletService.derive(mnemonic, 0);       // m/44'/60'/0'/0/0

// 签名消息
String sig = MessageSigner.signMessage(acct.privateKey(), "hello");
boolean ok = MessageSigner.verifyMessage(acct.address(), "hello", sig);

// 本地签名 EIP-1559 交易
SignedTransaction tx = TransactionSigner.signEip1559(
        acct.privateKey(), 11155111L, BigInteger.ZERO,
        BigInteger.valueOf(1_000_000_000L), BigInteger.valueOf(20_000_000_000L),
        21_000L, "0x70997970C51812dc3A010C7d01b50e0d17dc79C8",
        UnitConverter.ethToWei(new BigDecimal("0.001")), "");

// 嵌入撮合引擎
ExchangeService exchange = new ExchangeService(
        new BigDecimal("0.0002"), new BigDecimal("0.0005"),
        List.of(new MarketConfig("ETH-USDT", "ETH", "USDT", 2, 4,
                new BigDecimal("0.0001"), new BigDecimal("10"))));
exchange.deposit("alice", "USDT", new BigDecimal("100000"));
exchange.deposit("bob", "ETH", new BigDecimal("10"));
exchange.placeOrder(OrderRequest.limit("bob", "ETH-USDT", Side.SELL,
        new BigDecimal("3000"), new BigDecimal("1")));
PlaceOrderResult result = exchange.placeOrder(OrderRequest.limit("alice", "ETH-USDT", Side.BUY,
        new BigDecimal("3010"), new BigDecimal("1")));
// result.trades() -> 成交价 3000（maker 价），taker 获得价格改善
```

---

## 📡 API 一览

完整请求 / 响应示例见 [docs/API.md](docs/API.md)。

| 分组 | 方法与路径 | 说明 |
| --- | --- | --- |
| 钱包 | `POST /api/v1/wallets/generate` | 生成助记词 / 私钥 / 地址，可选加密为 keystore |
| 钱包 | `POST /api/v1/wallets/import/mnemonic` | 从助记词导入（可指定 index / passphrase） |
| 钱包 | `POST /api/v1/wallets/import/private-key` | 从私钥导入 |
| 钱包 | `POST /api/v1/wallets/derive` | 批量派生 `startIndex` 起的 `count` 个账户 |
| 钱包 | `POST /api/v1/wallets/keystore/encrypt` / `decrypt` | Keystore V3 加密 / 解密 |
| 钱包 | `POST /api/v1/wallets/sign-message` / `verify-message` | EIP-191 签名 / 验签 |
| 钱包 | `POST /api/v1/wallets/sign-typed-data` | EIP-712 签名 |
| 钱包 | `POST /api/v1/wallets/sign-transaction` | EIP-1559 / Legacy 交易签名 |
| 钱包 | `GET /api/v1/wallets/validate/address/{address}`、`POST .../validate/mnemonic` | 地址 / 助记词校验 |
| 链 | `GET /api/v1/chain/networks` | 已配置网络列表 |
| 链 | `GET /api/v1/chain/{network}/status` / `balance/{address}` / `nonce/{address}` / `gas-price` | 链状态、余额、nonce、gas |
| 链 | `GET /api/v1/chain/{network}/token/{token}/balance/{owner}` | ERC-20 余额（含 decimals / symbol） |
| 链 | `GET /api/v1/chain/{network}/tx/{hash}` | 交易回执 |
| 链 | `POST /api/v1/chain/{network}/broadcast` | 广播已签名交易 |
| 链 | `POST /api/v1/chain/{network}/transfer/native` / `transfer/erc20` | 原生币 / ERC-20 一键转账 |
| 交易 | `GET /api/v1/exchange/markets` | 市场列表与费率 |
| 交易 | `GET /api/v1/exchange/orderbook/{symbol}?depth=20` | 盘口深度 |
| 交易 | `GET /api/v1/exchange/trades/{symbol}?limit=50` | 最近成交 |
| 交易 | `POST /api/v1/exchange/orders` | 下单（LIMIT / MARKET，GTC / IOC / FOK / POST_ONLY） |
| 交易 | `DELETE /api/v1/exchange/orders/{orderId}?userId=` | 撤单 |
| 交易 | `POST /api/v1/exchange/orders/{orderId}/modify?userId=` | 改单（撤单 + 重新报单，生成新订单号） |
| 交易 | `GET /api/v1/exchange/orders/{orderId}`、`GET /api/v1/exchange/orders?userId=&symbol=` | 订单查询 / 当前委托 |
| 交易 | `GET /api/v1/exchange/accounts/{userId}` | 账户余额（available / frozen / total） |
| 交易 | `POST /api/v1/exchange/faucet` / `withdraw` | 演示充值 / 提现 |
| WS | `ws://localhost:8080/ws/exchange` | `subscribe` / `unsubscribe` / `ping`；推送 `welcome` / `snapshot` / `orderbook` / `trade` / `pong` / `error` |

错误响应统一为：

```json
{ "code": "INSUFFICIENT_BALANCE", "message": "Insufficient USDT balance: available 0, required 1503.25135", "timestamp": 1797931048680 }
```

常见错误码：`INVALID_ORDER`、`INVALID_AMOUNT`、`UNKNOWN_SYMBOL`、`INSUFFICIENT_BALANCE`、`ORDER_NOT_FOUND`、`ORDER_NOT_OWNED`、`ORDER_NOT_OPEN`、`INVALID_MODIFY`、`WALLET_ERROR`、`RPC_ERROR`、`TX_NOT_FOUND`、`INVALID_REQUEST`。

---

## ⚙️ 配置

所有配置位于 `server/src/main/resources/application.yml`（均可用 `--web3forge.xxx=` 或环境变量覆盖）：

```yaml
server:
  port: 8080
web3forge:
  rpc:
    networks:                       # 链名 -> RPC URL，可自由增删
      ethereum: https://ethereum-rpc.publicnode.com
      sepolia: https://ethereum-sepolia-rpc.publicnode.com
      polygon: https://polygon-bor-rpc.publicnode.com
      bsc: https://bsc-dataseed.binance.org
  exchange:
    maker-fee-rate: 0.0002
    taker-fee-rate: 0.0005
    markets:
      - symbol: ETH-USDT
        base-asset: ETH
        quote-asset: USDT
        price-scale: 2
        quantity-scale: 4
        min-quantity: 0.0001
        min-notional: 10
  demo:
    liquidity: true                 # 是否在启动时注入演示做市盘口
    reference-prices:
      ETH-USDT: 3000
```

---

## 🧪 测试

```bash
mvn clean verify        # 全部 82 个测试：wallet-core 40 + matching-engine 31 + server 11
```

- **wallet-core**：使用 Hardhat / MetaMask 公开测试向量验证 BIP-39/44 派生地址、EIP-55 校验和、EIP-191/EIP-712 签名恢复、EIP-1559/Legacy 交易解码、ERC-20 ABI 编解码；用 `com.sun.net.httpserver.HttpServer` 搭建本地 mock JSON-RPC 测试 `RpcClient`；Mockito 测试 `TransferService`。
- **matching-engine**：18 个撮合引擎单元测试 + 13 个交易所服务测试，覆盖价格-时间优先、各类 TIF / STP、市价单、撤改单、冻结与释放、手续费、资产守恒、多线程并发下单。
- **server**：MockMvc 测试交易所与钱包 REST API；`DemoLiquidityInitializer` 盘口不交叉断言；`RANDOM_PORT` 真实 WebSocket 集成测试。

---

## 🐳 Docker

```bash
docker build -t web3forge .
docker run --rm -p 8080:8080 web3forge
```

多阶段构建：`maven:3.9-eclipse-temurin-21` 构建 → `eclipse-temurin:21-jre` 运行。

---

## ⚠️ 安全声明与生产化清单

这是一个**教学 / 演示性质**的开源项目，请在了解以下限制后再用于真实场景：

1. **私钥与助记词处理**：钱包类 REST 接口按设计在请求体中接收私钥 / 助记词以演示本地签名流程，服务端不落盘、不记录日志，但**生产环境绝不应通过 HTTP 传输私钥**。请仅在本地或可信内网运行，或直接以 SDK 方式嵌入 `wallet-core` 在客户端本地签名。
2. **撮合与账户是内存态**：`ExchangeService` 的订单、成交、余额全部保存在内存中，重启即清空；演示做市商与 `faucet` 仅用于体验，**不是真实资产**。生产化需要接入持久化（数据库 / 事件日志）、风控、KYC、真实的充提链上监听与对账。
3. **撮合引擎未做持久化与灾备**：无订单簿快照 / 增量日志回放，单机单线程语义，仅保证进程内并发安全。
4. **链上网关**：默认使用公共 RPC 节点，可用性、速率限制与数据准确性不受本项目保证；请替换为自己的节点。
5. **接口无鉴权**：所有 REST / WebSocket 接口均未做认证与限流，仅适合本地演示。
6. **签名算法**：secp256k1（web3j 实现），Keystore V3 使用 scrypt；未包含硬件钱包、MPC、多签、账户抽象（ERC-4337）等高级能力。

---

## 🗺️ Roadmap

- [ ] 订单簿与成交流水持久化（H2 / PostgreSQL）+ 重启恢复
- [ ] REST 鉴权（JWT / API Key）与限流
- [ ] 限价单冰山委托、止损单
- [ ] 链上事件监听（充值自动入账）
- [ ] 多交易对并行撮合压测与基准报告
- [ ] Prometheus 指标与 Grafana 面板

欢迎 Issue / PR。

---

## 🤝 参与贡献

1. Fork 本仓库并创建特性分支：`git checkout -b feature/amazing-feature`
2. 确保 `mvn clean verify` 通过
3. 提交 Pull Request 并描述改动

## 📄 License

[MIT](LICENSE) © Web3Forge Contributors
