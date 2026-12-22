# Web3Forge API Reference

Base URL: `http://localhost:8080`

所有接口返回 `application/json`。金额字段使用十进制字符串 / JSON 数字（BigDecimal 以 plain 形式序列化，不使用科学计数法）。错误响应统一为：

```json
{
  "code": "INSUFFICIENT_BALANCE",
  "message": "Insufficient USDT balance: available 0, required 1503.25135",
  "timestamp": 1797931048680
}
```

| HTTP 状态 | 含义 |
| --- | --- |
| 400 | 请求参数 / 业务规则错误（`ExchangeException` → 对应 `code`；`WalletException` → `WALLET_ERROR`） |
| 404 | 资源不存在（如 `TX_NOT_FOUND`） |
| 502 | 上游 RPC 调用失败（`RPC_ERROR`） |
| 500 | 未预期错误（`INTERNAL_ERROR`） |

---

## 1. 钱包 `/api/v1/wallets`

### 1.1 生成钱包

`POST /api/v1/wallets/generate`

请求体可选（无 body 亦可）：

| 字段 | 类型 | 默认 | 说明 |
| --- | --- | --- | --- |
| words | int | 12 | 助记词词数：12 / 15 / 18 / 21 / 24 |
| passphrase | string | 空 | BIP-39 passphrase |
| index | int | 0 | 派生索引（`m/44'/60'/0'/0/{index}`） |
| password | string | 空 | 若提供（≥8 位），响应中附带加密后的 keystore |

响应：

```json
{
  "address": "0x37A5B83ED3B2F7400d2b144EaE590Fc4f068cd7A",
  "privateKey": "0x3563ad43862160df1ab0dd476e57a5c1e1101f47dcc9b82bc3c017323c7e9232",
  "mnemonic": "pride sad noble license annual airport almost struggle short detail popular load",
  "derivationPath": "m/44'/60'/0'/0/0",
  "index": 0
}
```

### 1.2 从助记词导入

`POST /api/v1/wallets/import/mnemonic`

请求体：`{ "mnemonic": "...", "passphrase": "", "index": 0, "password": "" }`

响应同 1.1（不含 `mnemonic`）。

### 1.3 从私钥导入

`POST /api/v1/wallets/import/private-key`

请求体：`{ "privateKey": "0x...", "password": "" }`（`password` 可选，用于返回 keystore）

响应：`{ "address": "...", "privateKey": "...", "keystore": "..." }`

### 1.4 批量派生

`POST /api/v1/wallets/derive`

请求体：

| 字段 | 类型 | 默认 | 说明 |
| --- | --- | --- | --- |
| mnemonic | string | 必填 | BIP-39 助记词 |
| passphrase | string | 空 | BIP-39 passphrase |
| startIndex | int | 0 | 起始索引 |
| count | int | 5 | 派生数量（1–100） |
| includePrivateKeys | boolean | false | 是否返回每个账户的私钥 |

响应：

```json
{
  "pathPrefix": "m/44'/60'/0'/0",
  "startIndex": 0,
  "accounts": [
    { "index": 0, "path": "m/44'/60'/0'/0/0", "address": "0x37A5..." }
  ]
}
```

### 1.5 Keystore 加密 / 解密

- `POST /api/v1/wallets/keystore/encrypt`，请求 `{ "privateKey": "0x...", "password": "password123" }`（密码 ≥ 8 位）
  响应：`{ "address": "0x...", "keystore": "{...v3 json...}" }`
- `POST /api/v1/wallets/keystore/decrypt`，请求 `{ "keystore": "{...}", "password": "password123" }`
  响应：`{ "address": "0x...", "privateKey": "0x..." }`

Keystore 为标准 Web3 Secret Storage V3（scrypt + aes-128-ctr），兼容 geth / MetaMask / ethers。

### 1.6 消息签名 / 验签（EIP-191）

`POST /api/v1/wallets/sign-message`

请求：`{ "privateKey": "0x...", "message": "hello web3forge" }`

响应：

```json
{
  "address": "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266",
  "message": "hello web3forge",
  "signature": "0xee5505405be699c1...1b"
}
```

`POST /api/v1/wallets/verify-message`

请求：`{ "address": "0x...", "message": "hello web3forge", "signature": "0x..." }`

响应：`{ "valid": true, "recoveredAddress": "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266" }`

### 1.7 EIP-712 结构化数据签名

`POST /api/v1/wallets/sign-typed-data`

请求：`{ "privateKey": "0x...", "typedDataJson": "{\"types\":{...},\"primaryType\":\"Mail\",\"domain\":{...},\"message\":{...}}" }`

响应：`{ "address": "0x...", "signature": "0x..." }`

### 1.8 交易签名（本地签名，不广播）

`POST /api/v1/wallets/sign-transaction`

请求体（整数字段均为十进制字符串，避免 JS 精度问题）：

| 字段 | 说明 |
| --- | --- |
| privateKey | 必填 |
| type | `"eip1559"`（默认）或 `"legacy"` |
| chainId | 必填，正整数 |
| nonce | 必填 |
| gasLimit | 必填 |
| to | 收款地址（部署合约时可为空） |
| value | wei，默认 `"0"` |
| data | 十六进制 calldata，默认空 |
| gasPrice | 仅 legacy 必填 |
| maxPriorityFeePerGas / maxFeePerGas | 仅 eip1559 必填 |

响应：

```json
{
  "rawTransaction": "0x02f86b0180843b9aca00...",
  "txHash": "0xc80e7d3f95bd1f545d5d86accf819aeee3c9b7c39ebc38d1f46b27f975fc43af",
  "from": "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266",
  "to": "0x70997970C51812dc3A010C7d01b50e0d17dc79C8",
  "type": "eip1559",
  "chainId": 1,
  "nonce": "0"
}
```

### 1.9 校验

- `GET /api/v1/wallets/validate/address/{address}` → `{ "valid": true, "checksumAddress": "0x5aAeb..." }`
  （全小写 / 全大写地址视为合法并返回 EIP-55 校验和形式；混合大小写地址必须通过 EIP-55 校验）
- `POST /api/v1/wallets/validate/mnemonic`，请求 `{ "mnemonic": "..." }` → `{ "valid": true, "wordCount": 12 }`

---

## 2. 链上网关 `/api/v1/chain`

路径参数 `{network}` 为 `application.yml` 中 `web3forge.rpc.networks` 配置的键（默认 `ethereum` / `sepolia` / `polygon` / `bsc`，大小写不敏感）。

| 方法 | 路径 | 响应示例 |
| --- | --- | --- |
| GET | `/networks` | `{"networks":[{"name":"ethereum","rpcUrl":"https://..."}]}` |
| GET | `/{network}/status` | `{"network":"sepolia","chainId":11155111,"blockNumber":"12388777"}` |
| GET | `/{network}/balance/{address}` | `{"network":"sepolia","address":"0x...","balanceWei":"123","balance":"0.000000000000000123"}` |
| GET | `/{network}/nonce/{address}` | `{"network":"sepolia","address":"0x...","nonce":"0"}` |
| GET | `/{network}/gas-price` | `{"network":"sepolia","gasPriceWei":"...","gasPriceGwei":"..."}` |
| GET | `/{network}/token/{token}/balance/{owner}` | `{"network":"sepolia","token":"0x...","owner":"0x...","symbol":"USDC","decimals":6,"balance":"1000000","formatted":"1"}` |
| GET | `/{network}/tx/{hash}` | 交易回执：`transactionHash`、`blockNumber`、`status`、`success`、`gasUsed`、`from`、`to`、`contractAddress`、`logCount`；未找到返回 404 `TX_NOT_FOUND` |
| POST | `/{network}/broadcast` | 请求 `{"rawTransaction":"0x..."}` → `{"network":"sepolia","txHash":"0x..."}` |
| POST | `/{network}/transfer/native` | 请求 `{"privateKey":"0x...","to":"0x...","amount":"0.001"}`（amount 单位为 ether）→ `TransferResult` |
| POST | `/{network}/transfer/erc20` | 请求 `{"privateKey":"0x...","token":"0x...","to":"0x...","amount":"1000000"}`（amount 为代币最小单位整数）→ `TransferResult` |

`TransferResult` 字段：`txHash`、`from`、`to`（交易目标，ERC-20 转账时为代币合约地址）、`asset`（`NATIVE` / `ERC20`）、`tokenContract`、`recipient`（最终收款人）、`amount`（最小单位）、`chainId`、`nonce`、`gasLimit`、`maxFeePerGas`、`maxPriorityFeePerGas`。

转账服务行为：自动读取 nonce、估算 gas（×1.2 向上取整，最低 21000）、建议小费默认 1 gwei、`maxFeePerGas = 建议 baseFee + 小费`，签名后广播并返回结果。

---

## 3. 交易所 `/api/v1/exchange`

### 3.1 市场与行情

`GET /api/v1/exchange/markets`

```json
{
  "makerFeeRate": 0.0002,
  "takerFeeRate": 0.0005,
  "markets": [
    {
      "symbol": "ETH-USDT", "baseAsset": "ETH", "quoteAsset": "USDT",
      "priceScale": 2, "quantityScale": 4, "minQuantity": 0.0001, "minNotional": 10,
      "baseVolume": 0, "quoteVolume": 0, "tradeCount": 0, "lastTradeTime": 0
    }
  ]
}
```

`GET /api/v1/exchange/orderbook/{symbol}?depth=20`（`depth` 1–200，默认 20）

```json
{
  "symbol": "ETH-USDT",
  "bids": [{ "price": 2997.00, "quantity": 2.0020, "orderCount": 1 }],
  "asks": [{ "price": 3003.00, "quantity": 1.9980, "orderCount": 1 }],
  "lastPrice": 3003.00, "lastQuantity": 0.5,
  "timestamp": 1797931053932, "sequence": 75
}
```

`bids` 按价格降序、`asks` 按价格升序；`sequence` 为全局递增序号。

`GET /api/v1/exchange/trades/{symbol}?limit=50`（`limit` 1–500）→ `Trade[]`，最新在前：

```json
[{
  "id": 1, "sequence": 74, "symbol": "ETH-USDT", "price": 3003.00, "quantity": 0.5,
  "quoteQuantity": 1501.50000000,
  "buyOrderId": 1000037, "sellOrderId": 1000014,
  "buyUserId": "alice", "sellUserId": "demo-mm",
  "takerSide": "BUY", "timestamp": 1797931053558
}]
```

### 3.2 下单

`POST /api/v1/exchange/orders`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| userId | string | 是 | 账户 ID |
| symbol | string | 是 | 如 `ETH-USDT` |
| side | string | 是 | `BUY` / `SELL` |
| type | string | 否 | `LIMIT`（默认）/ `MARKET` |
| timeInForce | string | 否 | `GTC`（默认）/ `IOC` / `FOK` / `POST_ONLY`（仅限价单） |
| price | number | 限价单必填 | 价格，小数位不超过 `priceScale` |
| quantity | number | 是 | 数量，小数位不超过 `quantityScale` |
| stpMode | string | 否 | `CANCEL_TAKER`（默认）/ `NONE` |

规则要点：

- 价格 / 数量必须 > 0，数量 ≥ `minQuantity`，名义价值（价格 × 数量）≥ `minNotional`
- 限价单按价格-时间优先撮合，成交价取 **maker 挂单价**（taker 获得价格改善）
- `POST_ONLY`：若会立即成交则整单拒绝（`POST_ONLY_WOULD_CROSS`）
- `FOK`：若当前盘口可成交量不足则整单拒绝（`FOK_INSUFFICIENT_LIQUIDITY`）
- `IOC`：立即成交可成交部分，剩余撤销（`IOC_REMAINDER_CANCELED`）
- `MARKET`：立即成交可成交部分，剩余撤销（`MARKET_REMAINDER_CANCELED`）；市价买单冻结金额按盘口估算
- `stpMode=CANCEL_TAKER`：若对手方订单与 taker 属于同一用户，则跳过该对手单；无其他可成交对手时 taker 剩余部分撤销（`SELF_TRADE_PREVENTED`）
- 买单冻结：`price × quantity × (1 + takerFeeRate)` 向上取整到 8 位小数，再加 `0.0001` 缓冲；卖单冻结 `quantity` 基础资产
- 成交时按实际成交额扣减冻结资金，手续费按 `takerFeeRate` / `makerFeeRate` 以计价资产（USDT）收取，计入 `EXCHANGE_FEES` 账户；订单终结时释放剩余冻结

响应 `PlaceOrderResult`：

```json
{
  "order": {
    "id": 1000037, "sequence": 73, "userId": "alice", "symbol": "ETH-USDT",
    "side": "BUY", "type": "LIMIT", "timeInForce": "GTC", "stpMode": "CANCEL_TAKER",
    "price": 3005, "quantity": 0.5, "filledQuantity": 0.5, "remainingQuantity": 0.0,
    "status": "FILLED", "createdAt": 1797931053558, "updatedAt": 1797931053558, "open": false
  },
  "trades": [
    {
      "id": 1, "sequence": 74, "symbol": "ETH-USDT", "price": 3003.00, "quantity": 0.5,
      "quoteQuantity": 1501.50000000, "buyOrderId": 1000037, "sellOrderId": 1000014,
      "buyUserId": "alice", "sellUserId": "demo-mm", "takerSide": "BUY", "timestamp": 1797931053558
    }
  ]
}
```

`OrderView` 字段：`id`、`sequence`、`userId`、`symbol`、`side`、`type`、`timeInForce`、`stpMode`、`price`、`quantity`、`filledQuantity`、`remainingQuantity`、`status`、`rejectReason`（被拒 / 撤销时出现）、`createdAt`、`updatedAt`、`open`。

`OrderStatus`：`NEW`、`PARTIALLY_FILLED`、`FILLED`、`CANCELED`、`EXPIRED`、`REJECTED`。

### 3.3 撤单 / 改单 / 查询

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| DELETE | `/orders/{orderId}?userId=alice` | 撤单，返回 `OrderView`（`status=CANCELED`，`rejectReason=USER_CANCELED`），并释放剩余冻结 |
| POST | `/orders/{orderId}/modify?userId=alice` | 请求 `{ "price": 2901, "quantity": 0.8 }`（字段均可选）；实现为撤销原单 + 以新价格数量重新报单，返回新的 `PlaceOrderResult`（新订单 ID，失去原时间优先） |
| GET | `/orders/{orderId}` | 单个订单（`OrderView`）；不存在返回 404 `ORDER_NOT_FOUND` |
| GET | `/orders?userId=alice&symbol=ETH-USDT` | 当前未完成委托列表（`symbol` 可选） |

错误码：`ORDER_NOT_FOUND`、`ORDER_NOT_OWNED`（撤单 / 改单非本人订单）、`ORDER_NOT_OPEN`、`INVALID_MODIFY`（改单既无价格也无数量）。

### 3.4 账户与演示资金

`GET /api/v1/exchange/accounts/{userId}`

```json
{
  "userId": "smoke1",
  "available": { "ETH": 10.5, "USDT": 98497.74925000 },
  "frozen": {},
  "total": { "ETH": 10.5, "USDT": 98497.74925000 }
}
```

`POST /api/v1/exchange/faucet`（演示充值）

请求：`{ "userId": "alice", "asset": "USDT", "amount": 100000 }`，响应为更新后的 `AccountSnapshot`。

`POST /api/v1/exchange/withdraw`

请求：`{ "userId": "alice", "asset": "USDT", "amount": 100 }`（仅可提取 `available` 部分），响应为更新后的 `AccountSnapshot`。

资产代码规则：`^[A-Z0-9]{1,20}$`（服务端自动转大写）。

---

## 4. WebSocket `/ws/exchange`

连接：`ws://localhost:8080/ws/exchange`

### 客户端 → 服务端

| op | 示例 | 说明 |
| --- | --- | --- |
| subscribe | `{"op":"subscribe","symbol":"ETH-USDT"}` | 订阅交易对；成功后推送 `snapshot`，此后实时推送该交易对的 `orderbook` 与 `trade` |
| unsubscribe | `{"op":"unsubscribe"}` | 取消该连接的全部订阅，返回 `{"type":"unsubscribed"}`（每个连接同时只订阅一个交易对，重复订阅会覆盖） |
| ping | `{"op":"ping"}` | 返回 `{"type":"pong"}` |

### 服务端 → 客户端

| type | 示例结构 |
| --- | --- |
| welcome | `{"type":"welcome","message":"...","symbols":["BTC-USDT","ETH-USDT","SOL-USDT"]}` |
| snapshot | `{"type":"snapshot","symbol":"ETH-USDT","orderbook":{...},"trades":[...],"makerFeeRate":0.0002,"takerFeeRate":0.0005}`（盘口为前 20 档） |
| orderbook | `{"type":"orderbook","data":{...OrderBookSnapshot...}}`（仅推送给已订阅该交易对的会话） |
| trade | `{"type":"trade","data":{...Trade...}}`（仅推送给已订阅该交易对的会话） |
| pong | `{"type":"pong"}` |
| error | `{"type":"error","message":"Unknown symbol: NOPE-USDT. Available: [BTC-USDT, ETH-USDT, SOL-USDT]"}` |

`orderbook` / `trade` 事件由撮合引擎监听器触发，经由单线程有界队列（容量 10000，丢弃最旧）广播，避免慢客户端阻塞撮合。

---

## 5. 演示做市商

当 `web3forge.demo.liquidity=true`（默认）时，应用启动后以用户 `demo-mm` 的身份，按 `web3forge.demo.reference-prices` 中每个市场的参考价，在上下各 6 档（每档间隔 0.1%）挂出双边限价单：

- 档位数量按每档约 6000 USDT 名义价值反推，并按市场 `quantityScale` 四舍五入
- 买一 = 参考价 × 0.999，卖一 = 参考价 × 1.001（以 `ETH-USDT` 参考价 3000 为例：买一 2997.00 / 2.0020，卖一 3003.00 / 1.9980）
- 盘口不会自成交，也不会有可成交的交叉盘
- `demo-mm` 的账户在播撒前通过演示充值获得足够的 USDT 与基础资产
