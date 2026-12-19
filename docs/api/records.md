# API · records（流水 / 退款 / 冲红更正 / 明细 / 审计链）

> 总则见 [README.md](README.md)。本文件 5 个接口，是系统的核心。
> 所有写入 = append-only 追加 `record` 并同事务推进 `ledger.chain_head_*`（串行）；没有 UPDATE / DELETE 物理记录。
> 权限：写操作 `账本: record.write`；读操作 `账本: 成员`；归档账本写 → `403/3008`。
> 字段与 hash 规范：`docs/db/schema.md` §3；领域规则：`docs/domain/domain-model.md` §4.4。

## 0. 记一笔的请求体（`RecordWriteBody`，POST 与 PUT 共用）

```json
{
  "businessType": "expense",
  "amount": 12000,
  "businessDate": "2026-12-19",
  "categoryId": "01J...",
  "ownerUserId": null,
  "tagIds": ["01J..."],
  "fromAccountId": "01J...",
  "toAccountId": null,
  "assetId": null,
  "liabilityId": null,
  "transferKind": null,
  "openingKind": null,
  "units": null,
  "principalAmount": null,
  "interestAmount": null,
  "remark": "午饭",
  "refundOf": null
}
```

| 字段 | 规则 |
|---|---|
| `businessType` | `income` / `expense` / `refund` / `transfer` / `opening` / `adjustment`（列表 `GET` 可筛选全部六类） |
| `amount` | 正整数分（`<=0` → `1002`）；冲红由服务端生成负数，客户端不能传负 |
| `businessDate` | 必填，`YYYY-MM-DD`，∈ `[账本创建日, 今天]`（`1003`） |
| `categoryId` | `income` / `expense` 必填（末级类别、方向一致）；`refund` 强制继承原单类别（传了不同值 → `1010`）；`transfer` / `opening` / `adjustment` 必须为 null（传了 → `1005`） |
| `ownerUserId` | 可空（= 公共支出）；须为账本 active 成员（`1006`）；`refund` 缺省继承原单 |
| `tagIds` | ≤10 个（`1004`），均须为本账本有效标签（`1006`）；`refund` 缺省继承原单（传 `[]` 表示清空） |
| 账户列 | 按业务类型填，见下表；须为本账本 `active` 账户（`1006`）；`refund` 的 `toAccountId` 缺省 = 原支出 `fromAccountId` |
| `transferKind` | 仅 `transfer` 非空；本接口只接受 `account_account`（`fromAccountId` + `toAccountId` 必填且不同）与 `external_in`（`toAccountId` 必填、`fromAccountId` 空、可选 `liabilityId`）；`account_asset` / `asset_account` 由资产接口生成，传了 → `1005` |
| `openingKind` | 仅 `opening` 非空；本接口只接受 `account`（`fromAccountId` 与 `toAccountId` **恰有其一**，且该账户无有效 opening，否则 `5007`）；`liability` → `1005`（走 `POST /liabilities`，见 master.md §6.2） |
| `assetId` | 本接口 **不允许**（传了 → `1005`；资产买入/提取走 master.md §5.2 / §5.5） |
| `liabilityId` | `expense`（还款）与 `transfer(external_in)`（借入）可选；须为本账本有效负债（`1006`）；`expense` 带 `liabilityId` 时 `principalAmount` / `interestAmount` 可填 |
| `units` | 本接口不允许（资产接口专用，传了 → `1005`） |
| `principalAmount` / `interestAmount` | 仅 `expense + liabilityId` 允许：皆空 → 不记负债（本金/利息 NULL，整笔按全额支出）；只填一项 → 另一项 = `amount − 该项`（为负 → `1009`）；两项都填 → 必须 `amount = principal + interest`（否则 `1009`）；本金 ≤ 当前剩余本金（否则 `1009`）；两项均 ≥ 0 |
| `refundOf` | 仅 `refund` 必填（原支出的 `logicalRecordId`）；其他类型传了 → `1005`；详见 §1.2 |
| `remark` | ≤200 字（`1004`）；`adjustment` 必填（原因）；`opening(account)` 可不填（服务端写「期初建账」） |
| `specialFlag` | 客户端不可传；`investment_loss` 只由资产提取差额生成 |

**按业务类型的账户方向（`from` = 流出，`to` = 流入）**

| businessType | `fromAccountId` | `toAccountId` | 备注 |
|---|---|---|---|
| `income` | 必须空（否则 `1007`） | 可空 | 收款账户 |
| `expense` | 可空 | 必须空（否则 `1007`） | 信用卡消费：`from = 信用卡` |
| `refund` | 必须空 | 可空（缺省原单 `from`） | 退款入账账户 |
| `transfer(account_account)` | 必填 | 必填，且二者不同（否则 `1007`） | 还款、取现等 |
| `transfer(external_in)` | 必须空 | 必填 | 借入；不关联负债时仅活动财产增加（用户自选） |
| `opening(account)` | 余额为负时填（金额取 `|余额|`） | 余额为正时填 | 二者恰有其一（`1008`） |
| `adjustment` | 调减时填 | 调增时填 | 二者恰有其一（`1008`），`remark` 必填 |

---

## 1. 写入接口

### 1.1 `POST /api/ledgers/{ledgerId}/records`（记一笔，含退款）

- 权限：`账本: record.write`；归档 `3008`。
- 请求：`RecordWriteBody`
- 响应：`RecordView`（新建的物理记录，`recordRole='normal'`，带服务端生成的 `id / seq / hash 链信息 / logicalRecordId / operationId`）
- 错误：`1001` 缺必填；`1002` 金额非法；`1003` 日期越界；`1004` 超长/标签超 10；`1005` 枚举非法/类型不支持该操作（含 `assetId`/`units`/`specialFlag` 非法传入）；`1006` 关联对象不存在、跨账本或已停用；`1007` 账户组合非法；`1008` 期初/调整方向列不满足或调整缺原因；`1009` 本息校验；`1010` 退款规则；`1012` 类别方向不符；`1020` 缺类别；`5007` 该账户已有有效期初；`5002`（无）。
- 服务端行为：按 §0 归一化与校验 → 生成 `logicalRecordId`（ULID）与 `operationId`（ULID）→ 快照字段（记账人/归属人/类别/标签/账户/资产/负债名称与尾号，按当前值）→ 追加链（`seq+1`，`prev_hash = 链尾`，hash 规范见 schema §3.3）→ 返回。

### 1.2 退款（`businessType='refund'`）

- 关联：`refundOf` = 原支出 `logicalRecordId`（必须是 `expense` 且存在当前有效记录，否则 `1010`）；`refund_of` 存储该逻辑单号。
- 继承与可改：`categoryId` **固定继承原单当前有效类别**（传不同 → `1010`；不传则自动）；`ownerUserId` / `tagIds` / `assetId` / `liabilityId` 缺省继承原单当前有效值，可显式覆盖；`toAccountId` 缺省原单 `fromAccountId`，可改（须 active 账户；缺省账户已停用 → `1006`，请显式传新账户）。
- 金额：`amount > 0`；同一原单 `Σ有效 refund.amount + 本次 amount ≤ 原单当前有效净额`，超出 → `1010`。
- 归期：按退款单自身 `businessDate`；统计上作为支出抵减（不是收入），见 [stats.md](stats.md)。
- 原单保护：原单存在有效退款时，删除原单 / 把原单金额改到低于累计退款 → `1010`。

### 1.3 还款（`businessType='expense'` + `liabilityId`）

- `principalAmount` / `interestAmount` 归一化见 §0；`principalAmount ≤ liability.remainingPrincipal`（超 → `1009`）。
- 还款后剩余本金 = 0 → 同事务把 `liability.status='settled'` 并写 `ledger_event(liability.settle)`。
- 三口径分流：统计现金流默认看 `amount`，会计口径只认 `interestAmount`（无 `liabilityId` 的普支出按全额），预算始终 `amount`（见 stats.md）。

### 1.4 `PUT /api/ledgers/{ledgerId}/records/{logicalRecordId}`（修改 = 冲红 + 更正）

- 权限：`账本: record.write`；归档 `3008`。
- 请求：`RecordWriteBody`（目标值全量；`businessType` 省略或必须等于当前有效记录的类型）
- 响应：
  ```json
  { "reversal": RecordView, "correction": RecordView, "periodShifted": false }
  ```
- 错误：`4002` 该逻辑单不存在或已无当前有效记录（已删除 / 不在本账本）；`1019` 修改了不可变字段（`businessType`、`refundOf`、`assetId`、`transferKind`、`openingKind`；类型记错请删除后重记）；其余同 §1.1 的校验码。
- 规则（同事务，两条新记录共用**新 `operationId`**，`logicalRecordId` 沿用原单）：
  - **`reversal`**：继承当前有效记录全部业务字段，`amount` / `units` / `principalAmount` / `interestAmount` 取反，`businessDate` **继承原单业务日期**，`reversalOf = 原有效记录.id`，`recordRole='reversal'`；
  - **`correction`**：按请求目标值重写，正金额，`recordRole='correction'`，`businessType` 继承原单；
  - **日期规则（D52）**：请求 `businessDate` 省略或等于原单当前 `businessDate` → **继承原单日期**（`periodShifted=false`）；传了不同的合法日期 → 用新日期并 `periodShifted=true`（跨期改期：原月仅剩冲红 −原额，新月 +新额）；
  - 原单存在有效退款时，新 `amount` 不得低于累计有效退款（`1010`）；修改 `refund` 自身同理（累计 ≤ 原单净额，`1010`）；
  - 修改 `expense + liabilityId` 时按 §0 归一化；本金累计仍不得超过剩余本金（`1009`）；
  - 链上追加 2 条（先 `reversal` 后 `correction`），逐条算 hash 并更新链头。

### 1.5 `DELETE /api/ledgers/{ledgerId}/records/{logicalRecordId}`（删除 = 仅冲红）

- 权限：`账本: record.write`；归档 `3008`。
- 响应：`{ "reversal": RecordView }`
- 错误：`4002` 无当前有效记录；`1010` 原支出存在有效退款（需先冲红相关退款）。
- 规则：追加 1 条 `reversal`（新 `operationId`，同 `logicalRecordId`，继承原单日期与字段、金额/笔数/本息取反）；此后该逻辑单 `effective = null`（明细默认不再显示，逻辑单详情仍可查）。删除一笔 `refund` 合法 → 释放原单可退额度。

---

## 2. 查询接口

### 2.1 `GET /api/ledgers/{ledgerId}/records`

- 权限：`账本: 成员`（审计者同）
- 查询参数：

| 参数 | 说明 |
|---|---|
| `scope` | `effective`（默认，当前有效态）/ `all`（全部物理记录，含 `reversal`、被替换的 `correction`、已删除原单——审计页用） |
| `businessType` | 可逗号分隔多值：`income,expense,refund,transfer,opening,adjustment` |
| `dateFrom` / `dateTo` | 按 `businessDate` 闭区间 |
| `categoryId` | 含子树（`includeSubcategories` 默认 `true`，传 `false` 仅该末级） |
| `ownerUserId` | 成员 userId；`public` 表示 `owner_user_id IS NULL` |
| `tagId` | 标签筛选（基于流水标签快照） |
| `accountId` | `from_account_id` 或 `to_account_id` 命中 |
| `assetId` / `liabilityId` / `planId` | 按对应列 |
| `specialFlag` | `investment_loss` → 只筛投资亏损 `expense` |
| `keyword` | `remark_snapshot` 模糊（`LIKE %kw%`，≤50 字） |
| `page` / `size` | 分页（默认 1 / 20，最大 100） |

- 响应：`Page<RecordView>`；`scope=effective` 时仅当前有效态（`normal` / 未被冲销的 `correction`）；排序默认 `businessDate DESC, seq DESC`。
- 规则：所有过滤在本账本内；`page` 越界返回空 `items`（不报错）；同时会有 `summary` 吗？——**不含**，汇总走 stats。

### 2.2 `GET /api/ledgers/{ledgerId}/records/{logicalRecordId}`（逻辑单详情 + 冲红链）

- 权限：`账本: 成员`
- 响应：
  ```json
  {
    "logicalRecordId": "01J...",
    "effective": { "...": "RecordView 或 null（已删除）" },
    "refundedAmount": 0,
    "refundableAmount": 12000,
    "refunds": [],
    "history": [
      {
        "operationId": "01J...", "createdAt": 1766121600000,
        "actorUserId": "01J...", "actorName": "小明",
        "reversal": null, "correction": { "...": "RecordView（本次为 normal 创建）" },
        "periodShifted": false
      }
    ]
  }
  ```
- 字段规则：
  - `effective`：当前有效记录（`RecordView`）；已删除 → `null`；
  - `refundedAmount` / `refundableAmount`：仅 `expense` 逻辑单有意义（`refundedAmount = Σ有效 refund`，`refundableAmount = 当前有效净额 − refundedAmount`）；其他类型分别返回 0 / `null`；
  - `refunds`：指向本逻辑单的有效退款（`RecordView[]`，按 `seq ASC`）；
  - `history`：按 `operationId` 分组（**最新在前**）：每组 `reversal`（当次冲红，首条创建为 null）与 `correction`（当次更正/创建）至少其一；`periodShifted=true` 表示该次更正显式改了业务日期；
  - 逐次还原靠 `history`（`operationId` + `reversalOf`），有效态靠 `effective`（`logicalRecordId`）。
- 错误：`4002` 逻辑单不存在或不在当前账本。
