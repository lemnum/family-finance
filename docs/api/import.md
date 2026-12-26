# API · import（微信 / 支付宝个人账单导入）

> 总则见 [README.md](README.md)。本文件 5 个接口。
> 定位：**手动文件导入**（不做个人 API 同步）。把微信「用于个人对账」账单、支付宝「个人对账」账单（CSV / XLSX / 加密 zip）解析为草稿 → 客户端确认 / 批量修正 → 整批一个事务入账。
> 权限：全部要求入口账本 `账本: record.write`（预览也是：只读接口之外要写权限，因为预览会读规则与已导入记录用于去重）；归档账本 `403/3008`。
> 表定义：`docs/db/schema.md` §4.15（`import_batch` / `import_item` / `import_rule`）。**不改 `record` 表**：来源追溯落在 `import_item.record_logical_id`。

## 0. 文件格式与解析口径

| 项 | 约定 |
|---|---|
| `source` | `wechat`（微信）/ `alipay`（支付宝）；其余 `1005` |
| 支持文件 | `.csv`（UTF-8 / UTF-8 BOM / UTF-16 / GB18030 自动识别）、`.xlsx`（单工作表，最小 zip+XML 解析）、`.zip`（可加密：ZipCrypto / AES，`password` 传入；包内 CSV / XLSX；也支持直接上传 xlsx——内部含 `xl/workbook.xml` 即按 xlsx 处理）；`.xls` 不支持（`1032` 提示另存为 xlsx/csv）；小程序上传的临时文件名可能无后缀，未知扩展名按内容嗅探（zip 头 → 压缩包 / xlsx，否则按文本 CSV，表头不匹配仍报 `1032`） |
| 大小 / 行数 | 单文件 ≤ 10MB（multipart 超限 → `1032`），解析后 ≤ 5000 行（`1032`，请按月导出）；文件名 ≤ 120 字（`1004`） |
| 表头定位 | 在前 60 行里找包含「交易时间」+「收/支」+「金额」的表头行（微信说明行 / 汇总行、支付宝新旧版表头自动跳过）；**按列名匹配，不依赖列序** |
| 列名兼容 | 交易时间 / 交易类型 / 交易分类（支付宝平台分类）/ 交易对方 / 商品或商品说明 / 收/支 / 金额(元) 或 金额 / 支付方式 或 收/付款方式 / 当前状态 或 交易状态 / 交易单号 或 交易订单号 / 商户单号 或 商家订单号 / 备注 |
| 金额 | 去 `¥`、千分位、空白；转整数分（误差 > 0.5 分 → 行 `amount` issue） |
| 日期 | 取「交易时间」的日期部分；兼容 `2026-12-20 12:30:45` / `2026/12/20` / `20261220` / Excel 序列号（1900 系统）；非法日期 → 行 `date` issue |
| 方向 | `收/支`：`支出` → expense，`收入` → income，`不计收支` → transfer（中性交易：零钱通转入、信用卡还款、提现、理财申购赎回等，做成 `transfer(account_account)`） |
| 退款行 | `收入` 且含「退款」→ `refund`（按交易单号反查本批或本账本已导入的支出行得到 `refundOfKey`） |
| 关闭行 | 当前状态含「已关闭 / 已退款 / 失败」等 → `action='skip'` + flag `closed` |
| 去重键 | `externalKey`：有交易单号 → `no:<单号>:<o|i|t>`（o=支出、i=收入、t=不计收支）；无单号 → `h:<内容 sha256 前 40 位>`。单号清洗去掉前导 `'`/空白/`\t` |

---

## 1. `POST /api/ledgers/{ledgerId}/imports/preview`（上传并解析预览，不落库）

- 权限：`账本: record.write`（入口账本即路径账本；另需对其余可写账本读取主数据用于「改目标账本」候选）。
- 请求：`multipart/form-data`
  - `file`：账单文件（必填；缺失或空文件 → `1001`）
  - `source`：`wechat` / `alipay`（必填）
  - `password`：zip 解压密码（可空；错密码 / 损坏 → `1032`）
- 响应 `data`：

```json
{
  "entryLedgerId": "01J...",
  "source": "wechat",
  "fileName": "微信支付账单(202611).csv",
  "today": "2026-12-25",
  "targets": [
    {
      "id": "01J...", "name": "家庭账本", "createdDate": "2026-01-01", "isEntry": true,
      "accounts": [{ "id": "01J...", "name": "招商银行", "tailNo": "1234" }],
      "members": [{ "userId": "01J...", "name": "小明" }],
      "categories": {
        "income": [{ "id": "01J...", "name": "工资", "path": "收入/工资", "direction": "income" }],
        "expense": [{ "id": "01J...", "name": "外卖", "path": "餐饮/外卖", "direction": "expense" }]
      }
    }
  ],
  "payMethods": [{ "key": "招商银行(1234)", "label": "招商银行(1234)", "count": 12, "accountId": "01J..." }],
  "stats": {
    "total": 60, "included": 48, "blocked": 6, "duplicate": 4,
    "expenseCount": 30, "incomeCount": 5, "transferCount": 10, "refundCount": 3, "skipCount": 4,
    "expenseTotal": 1234500, "incomeTotal": 800000
  },
  "items": [
    {
      "rowNo": 5, "externalKey": "no:4200001:o", "externalNo": "4200001",
      "date": "2026-11-20", "dateTime": "2026-11-20 12:30:45", "amount": 3850,
      "payMethod": "招商银行(1234)", "counterparty": "美团", "goods": "订单A",
      "platformType": "商户消费", "platformCategory": null, "status": "支付成功",
      "ledgerId": "01J...", "categoryId": "01J...", "categoryName": "餐饮/外卖",
      "fromAccountId": "01J...", "toAccountId": null,
      "ownerUserId": "01J...", "ownerName": "小明",
      "remark": "订单A", "refundOfKey": null,
      "action": "expense", "origAction": "expense", "issues": [], "flags": [], "included": true
    }
  ]
}
```

- `targets`：入口账本 + 当前用户有 `record.write` 且 `status='active'` 的其他账本（`isEntry` 标入口）；`accounts` 仅 `active`；`members` 为 active 成员；`categories` 仅**末级**类别（`path` 为「父/子」全路径）。
- `payMethods`：账单里出现的支付方式聚合（按首次出现顺序；`key` 为空串表示未注明，`label` 展示用）；`accountId` 是建议映射账户，映射区可整体改并「记住」（写入 `import_rule`，可选 `scope=private` 仅自己可用）。
- 规则作用域：预览只套用**入口账本的共享规则（`scope=shared`）+ 当前用户自己的私有规则（`scope=private`）**；同一 `(ruleType, matchField, matchKey)` 两者并存时**私有优先**；其他成员的私有规则不可见也不生效。
- `skip` 规则（支付方式→默认跳过）：命中的行 `action='skip'`（`included=false`）并带 `ruleSkip` flag，不因缺账户/类别记入 `issues`/`blocked`；该行仍保留按原方向算出的建议字段与 `origAction`（如 `expense`），客户端可改回入账。
- `stats`：`included` 计入行数；`blocked` = 有 `issues` 的行数；`duplicate` = 带 `duplicate` flag 的行数；`expenseCount/incomeCount/transferCount/refundCount` 只统计 `included=true` 的行，`expenseTotal/incomeTotal` 为其金额合计（分）；`skipCount` 为 `action='skip'` 的行数。
- 预览**不写任何表**：草稿（含用户后续编辑）由客户端持有，提交时整批上传。

**行字段 `action`**：`expense` / `income` / `transfer` / `refund` / `skip`；**`origAction`**：该行未被跳过规则 / 关闭行改写前的方向（普通行与 `action` 相同；关闭行为 `skip`；`skip` 规则命中行为原方向，用于改回入账）。
**行 `issues`（阻断项，任一存在则 `included=false`）**：

| issue | 含义 | 解决 |
|---|---|---|
| `amount` | 金额非法 | 不可入账（改 action=skip） |
| `date` | 日期非法 | 同上 |
| `fromAccount` | 支出 / 转账缺转出账户 | 选账户 |
| `toAccount` | 收入 / 转账缺转入账户（或与转出相同） | 选账户 |
| `category` | 支出 / 收入缺类别（须末级且方向一致） | 选类别 |
| `beforeLedger` | 日期早于目标账本创建日（按入口账本创建日判定；改账本后会重算） | 改账本或 skip |
| `future` | 日期晚于今天 | 通常说明账单文件异常 |
| `refundUnmatched` | 退款行找不到原支出 | 改 action 或 skip |

**行 `flags`（提示，不直接阻断，但 `duplicate` / `prevSkipped` 使 `included=false`）**：

| flag | 含义 |
|---|---|
| `duplicate` | 本批内重复键，或该账本该来源已入账（`import_item` 存在且非 skip） |
| `prevSkipped` | 该账本该来源上次提交时被忽略（`import_item.action='skip'`），可重新勾选入账（提交会更新该 `import_item`） |
| `closed` | 关闭 / 失败行（`action='skip'`） |
| `ruleSkip` | 命中「支付方式→默认跳过」规则（`action='skip'`；改回入账后不再保留，改回跳过时恢复） |
| `refundedHint` | 状态文本含「已全额退款」等，提示可能有对应退款行（非退款行本身） |

- `included = issues 为空 && !duplicate && !prevSkipped && action != 'skip'`（预览初始判定；客户端可按用户编辑重算）。

**初始建议（服务端按入口账本规则 + 主数据推断，客户端可任意改；规则命中顺序为共享规则 → 自己的私有规则覆盖同键，再走主数据匹配）**

| 字段 | 顺序 |
|---|---|
| 账户（`fromAccountId` 支出/转账，`toAccountId` 收入） | ① `account` 规则（`pay_method` 精确等于 `payMethod`）② 支付方式尾号 4 位匹配账户 `tailNo` ③ 去 `(xxxx)` 后与账户名精确 ④ 去 `(xxxx)` 后与账户名互相包含（去空格后的规范化） |
| 转账 `toAccountId` | 在 `counterparty/goods/platformType/remark` 文本中出现的另一个账户名（规范化后最长匹配，不能等于 `fromAccountId`） |
| 类别（支出 / 收入） | ① `category` 规则（`keyword` 为对应文本字段包含关系，按 `matchKey` 长度降序优先、等长时私有规则先于共享规则；方向须与行一致）② 支付宝 `交易分类` 平台分类名等于某末级类别名 ③ `goods` 包含某末级类别名（最长优先）；支出与收入分别只在对应方向末级里找 |
| 初始 `action` | 关闭 / 失败行 → `skip`；命中 `skip` 规则（`pay_method` 精确等于 `payMethod`，共享或自己的私有）→ `skip` + `ruleSkip`；退款行 → `refund`；其余按 `收/支` → `expense` / `income` / `transfer` |
| 归属人 `ownerUserId` | `owner` 规则（`pay_method` 精确）→ 命中且 `targetId=null` 表示公共；否则默认当前导入人 |
| `remark` | `goods` 优先，否则 `counterparty`，否则 `platformType`；截断 200 字 |
| 退款行 | 类别 / 归属人 / 入账账户留空 = 入账时继承原单；`refundOfKey` 为原支出行的 `externalKey` |

- 错误：`1001` 缺文件/空文件/文件名超长；`1004` 文件名超 120；`1005` source 非法；`1032` 无法解析 / 无表头 / 不支持格式 / 密码错 / 超 10MB / 超 5000 行（`message` 可直接展示）；`3008` 归档；`4001` 非成员或账本不存在；`3006` 无 `record.write`。

---

## 2. `POST /api/ledgers/{ledgerId}/imports`（确认入账，整批一个事务）

- 权限：`账本: record.write`（路径账本为入口账本；`items[].ledgerId` 可指向其他有 `record.write` 的 active 账本，逐行校验）。
- 请求：

```json
{
  "source": "wechat",
  "fileName": "微信支付账单(202611).csv",
  "items": [
    {
      "ledgerId": "01J...",
      "externalKey": "no:4200001:o", "externalNo": "4200001",
      "action": "expense",
      "date": "2026-11-20", "amount": 3850,
      "categoryId": "01J...", "fromAccountId": "01J...", "toAccountId": null,
      "ownerUserId": "01J...", "remark": "订单A",
      "refundOfKey": null
    }
  ],
  "remember": [
    { "ledgerId": "01J...", "ruleType": "account", "matchField": "pay_method", "matchKey": "招商银行(1234)", "targetId": "01J..." }
  ]
}
```

| 字段 | 规则 |
|---|---|
| `source` | 必填，`wechat` / `alipay`（`1005`） |
| `fileName` | 可空，≤120（`1004`） |
| `items` | 必填非空（`1001`），≤5000（`1032`）；按数组顺序编号「第 N 行」（N 从 1 起）用于错误文案 |
| `items[].ledgerId` | 可空 = 入口账本；否则须为可写 active 账本（`404/4001`、`3008`、`3006`） |
| `items[].externalKey` | 必填（`1001`），≤200（`1004`） |
| `items[].action` | `expense` / `income` / `transfer` / `refund` / `skip`（`1005`） |
| `items[].date` | 入账行必填 `YYYY-MM-DD`（`1003`），须 ∈ `[目标账本创建日, 今天]`（`1003`） |
| `items[].amount` | 入账行必填正整数分（`1001` / `1002`）；skip 行可空 |
| `items[].categoryId` | `expense`/`income` 必填末级且方向一致（`1020`/`1012`/`1006`）；`transfer` 忽略；`refund` 可空（继承原单），给了须与原单类别一致（`1010`） |
| `items[].fromAccountId` / `toAccountId` | 按业务类型：支出 from、收入 to、转账 from+to 且不同（`1007`）、退款 to 可空（继承原单）；均须目标账本 active 账户（`1006`） |
| `items[].ownerUserId` | 可空 = 公共；须目标账本 active 成员（`1006`）；退款缺省继承原单 |
| `items[].remark` | ≤200（`1004`） |
| `items[].refundOfKey` | `refund` 必填：原支出的 `externalKey`（优先本批已入账的支出，其次该账本该来源已导入且未 skip 的支出；找不到 `1010`） |
| `remember[]` | 可选，规则字段同 §4（`ledgerId` 可空 = 入口账本；`scope` 缺省 `shared`，`private` 仅保存人自己可见可用；支持 `account` / `category` / `owner` / `skip`，`skip` 不带 `targetId`）；**宽松模式**：非法条目（含 `scope` 非法）静默忽略，不影响已入账 |

- 行为（单事务）：
  1. 逐行按 `ledgerId + "|" + externalKey` 去重：批内重复、或目标账本该来源已有非 skip 的 `import_item` → 不计入也不报错，计 `duplicate`（**即使该行 `action=skip`**，已入账行再次提交仍按重复计，不会被改写）。
  2. `skip` 行 → 计 `skipped` 并留痕（首次插入 `action='skip'`，已有 `prevSkipped` 行更新批次号）。
  3. `refund` 行延后到第二遍，确保本批先写的原支出已拿到 `logicalRecordId`。
  4. 入账行走既有记账用例 `RecordService` 校验并 `RecordSupport.append`（`recordRole='normal'`，不冲红、不改动任何已有流水）；同一目标账本在本次提交内共用**一个新 `operationId`**；`transfer` 固定 `transferKind='account_account'`。
  5. 任一入账行校验失败 → 整批回滚，错误 `message` 前缀「第 N 行：」（保留原错误码，如 `1003` / `1020` / `1007`）。
  6. 写 `import_batch`（入口账本、总/入账/跳过/重复计数、`period_start/period_end` 取本批 `date` 最小/最大）与 `import_item`（`record_logical_id` 记逻辑单号）。
- 响应 `data`：

```json
{
  "batchId": "01J...",
  "total": 60, "imported": 48, "skipped": 8, "duplicate": 4,
  "results": [{ "ledgerId": "01J...", "imported": 48, "skipped": 8, "duplicate": 4 }]
}
```

- `results` 按目标账本分组（首项为入口账本，其后按首次出现）；入账的 `record` 可通过 `GET .../records` 查看。
- 错误：`1001` 缺 source/items/必填/externalKey/金额格式；`1002` 金额非正整数分；`1003` 日期非法或越界；`1004` 超长；`1005` source / action 非法或该业务类型不支持；`1006` 账户/类别/归属人不存在或停用；`1007` 账户组合非法；`1010` 退款规则（原单找不到 / 累计超原单 / 类别不一致）；`1012` 类别方向不符；`1020` 缺类别；`1032` >5000 行；`4001`/`3006`/`3008`；`4006`（规则目标不存在时经 lenient 忽略，不会出现）；`4001` 目标账本不可用带「第 N 行」。

---

## 3. `GET /api/ledgers/{ledgerId}/import-rules`（规则列表）

- 权限：`账本: 成员`（所有 active 成员可读）。
- 响应：`data` 为数组（不分页，共享规则在前、自己的私有规则在后，各自按 `created_at, id` 排）：

```json
[{ "id": "01J...", "ruleType": "account", "matchField": "pay_method", "matchKey": "招商银行(1234)",
   "targetId": "01J...", "targetName": "招商银行", "scope": "shared" }]
```

- **可见范围**：共享规则（`scope=shared`）+ 当前用户自己的私有规则（`scope=private`）；其他成员保存的私有规则既不返回，也不参与预览建议。
- `scope`：`shared` = 账本共享（所有成员可见、命中）；`private` = 仅保存人自己可见、命中。
- `ruleType`：`account`（支付方式→账户）/ `category`（关键词→类别）/ `owner`（支付方式→归属人，`targetId=null` 表示「公共」，`targetName=null`）/ `skip`（支付方式→默认跳过，`targetId=null`、`targetName=null`，命中行预览时默认 `action='skip'`，可改回入账）。
- `targetName` 取当前值快照；目标被删/停用时为 `null`（规则保留但不再生效）。
- 错误：`4001` 非成员。

## 4. `POST /api/ledgers/{ledgerId}/import-rules`（新增 / 覆盖一条规则）

- 权限：`账本: record.write`；归档 `3008`。
- 请求：`{ ruleType, matchField, matchKey, targetId, scope? }`
  - `ruleType=account` ⇒ `matchField` 必须 `pay_method`，`targetId` 必填且为 active 账户（`1001`/`1006`）；
  - `ruleType=category` ⇒ `matchField` 必须 `keyword`，`targetId` 必填且为末级类别（`1001`/`1006`）；
  - `ruleType=owner` ⇒ `matchField` 可 `pay_method`，`targetId` 可空（公共）或 active 成员 userId；
  - `ruleType=skip` ⇒ `matchField` 必须 `pay_method`，`targetId` 必须为空（`1005`；命中行预览默认跳过，可改回入账）；
  - `matchKey` 必填、trim 后非空、≤64 字（`1001`/`1004`）；
  - `scope` 可空（缺省 `shared`）：`shared` 账本共享；`private` 仅保存人自己可见、命中，保存人须有 `record.write`；其他值 `1005`。
- 唯一键 `(ledgerId, scopeUserId, ruleType, matchField, matchKey)`（`scopeUserId` 空串 = 共享）：**同键同作用域覆盖**（更新 `targetId` / `updatedAt`，不新增行，保留原 `id`）；同一键可同时有一条共享规则与各成员各自的私有规则。
- 响应：规则视图（同 §3 元素，含 `id` 与 `scope`）。
- 错误：`1001` 缺字段；`1004` 超长；`1005` 枚举 / 字段组合 / `scope` 非法（如 account+keyword）；`1006` 目标账户/类别/成员不存在或停用；`3006`/`3008`/`4001`；并发插入冲突 `5002`。

## 5. `DELETE /api/ledgers/{ledgerId}/import-rules/{ruleId}`（删除规则）

- 权限：`账本: record.write`；归档 `3008`。
- 可删范围：共享规则（任意有 `record.write` 的成员可删）或**自己**的私有规则；其他成员的私有规则与「不存在」同样返回 `404/4006`（不暴露存在性）。
- 响应：`data: null`。
- 错误：`404/4006` 规则不存在、不属于该账本，或为其他成员的私有规则；`3006`/`3008`/`4001`。

---

## 6. 与记录的对应 / 已知边界

| 关注点 | 落点 |
|---|---|
| 不改 `record` 表、不改 hash 规范 | 来源追溯只在 `import_item`（`record_logical_id` ↔ 逻辑单号，跨冲红/更正稳定） |
| 中性交易 → 账户间转账 | `action='transfer'` → `transferKind='account_account'`；同一笔零钱↔银行卡内转不产生收支 |
| 关闭 / 失败行 | `action='skip'` + `closed`；可手动改 action 入账，但 `issues` 仍会拦截缺类别/账户 |
| 退款行反查原单 | 只认同一账本、同一来源、`external_no` 相等的已导入支出；跨月退款（原单在更早月份已导入）靠 `import_item` 的 `external_no` 索引命中；原单在本批内则靠批内映射 |
| 已入账行不重复 | `import_item` 唯一 `(ledger_id, source, external_key)`；已入账行再次提交计 `duplicate` 并跳过 |
| 改目标账本 | 客户端做同名重映射（类别/账户按 `name` 或 `path` 匹配到目标账本的同名项，匹配不到则置空让用户选）；服务端只按提交值校验 |
| 记忆规则 | `import_rule` 仅在预览时作用于**入口账本**；范围为「账本共享 + 自己的私有」，同键私有优先；`skip` 规则把命中支付方式的行默认置为跳过（用户仍可在预览改回入账）；改到其他账本的行由客户端在切换时重算/提示 |
| 账单样例 / 格式变动 | 微信新版若导出 xlsx（含说明行）也支持；支付宝旧版 GBK CSV 支持；旧版 `.xls` 不支持 |
