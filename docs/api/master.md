# API · master（类别 / 标签 / 账户 / 资产 / 负债）

> 总则见 [README.md](README.md)。本文件 25 个接口。
> 除 `GET /api/category-templates*` 外，路径均含 `{ledgerId}`：先过 L2（active 成员，否则 `404/4001`；写操作归档 → `403/3008`）。
> 记账产生的 `record` 统一在 [records.md](records.md) 的 `RecordView` 描述；本文件这些「带写流水」的接口返回嵌入的 `record` / `records`。

## 0. 视图

**`CategoryView`**：`{ "id", "direction", "parentId", "name", "color", "sortOrder", "status", "children": [CategoryView] }`

**`TagView`**：`{ "id", "name", "color" }`

**`AccountView`**
```json
{ "id": "01J...", "name": "招行储蓄卡", "type": "bank", "tailNo": "1234", "currency": "CNY",
  "creditLimit": null, "status": "active", "remark": null, "balance": 1234500,
  "hasOpening": true, "createdAt": 1766121600000, "updatedAt": 1766121600000 }
```
`balance` = 链投影（schema §5.2，可为负）；`hasOpening` = 是否存在有效 `opening(account)` 流水。

**`AssetView`**
```json
{ "id": "01J...", "name": "稳健理财A", "assetType": "wealth", "code": null,
  "costAmount": 1000000, "totalUnits": 100, "unitLabel": "份",
  "startDate": "2026-01-01", "endDate": "2027-01-01", "expectedReturn": 50000,
  "status": "holding", "accountId": "01J...", "excludeFromNetWorth": false, "remark": null,
  "remainingUnits": 100, "remainingCost": 1000000,
  "createdAt": 1766121600000, "updatedAt": 1766121600000 }
```
`remainingUnits` / `remainingCost` 为链投影（schema §5.3）；`meta` 类扩展字段 V1 接口不暴露（`meta_json` 仅存储预留）。

**`LiabilityView`**
```json
{ "id": "01J...", "name": "房贷", "liabilityType": "mortgage",
  "initialPrincipal": 100000000, "remainingPrincipal": 98000000,
  "accountId": "01J...", "ownerUserId": null, "startDate": "2025-01-01", "endDate": "2055-01-01",
  "status": "active", "remark": null, "createdAt": 1766121600000, "updatedAt": 1766121600000 }
```

---

## 1. 类别模板（平台级，只读）

### 1.1 `GET /api/category-templates`

- 鉴权：登录。
- 响应：`[{ "templateKey": "family_default", "templateName": "家庭常用", "categoryCount": 28 }]`

### 1.2 `GET /api/category-templates/{templateKey}`

- 鉴权：登录。
- 响应：`{ "templateKey", "templateName", "income": [CategoryView], "expense": [CategoryView] }`（`id` 为模板节点 id；`status` 恒 `active`）
- 错误：`4011` 模板不存在。

---

## 2. 类别（账本级）

### 2.1 `GET /api/ledgers/{ledgerId}/categories`

- 权限：`账本: 成员`
- 查询：`includeDisabled?`（默认 `false`；管理页传 `true`）
- 响应：`{ "income": [CategoryView], "expense": [CategoryView] }`（各为树，根节点 `parentId=null`，子节点挂 `children`，同级按 `sortOrder, name` 排序）

### 2.2 `POST /api/ledgers/{ledgerId}/categories`

- 权限：`账本: category.write`
- 请求：`{ "direction": "expense", "parentId": null, "name": "外卖", "color": "#FF8800", "sortOrder": 10 }`
- 响应：`CategoryView`（单节点，`children: []`）
- 错误 / 规则：
  - `direction ∈ {income, expense}`（`1005`）；`name` 1–32 字、同父同方向有效重名 → `5002`；
  - `parentId` 必须存在、属于本账本、同 `direction`、且 `status='active'` → 否则 `1006` / `1012`；
  - 层级 ≤3（根为第 1 级）→ 超过 `1012`；
  - 写 `ledger_event(action='category.create', targetType='category', targetId=id, after={direction,parentId,name,color})`。

### 2.3 `PATCH /api/ledgers/{ledgerId}/categories/{categoryId}`

- 权限：`账本: category.write`
- 请求（至少一项）：`{ "name": "外卖餐", "color": "#FF8800", "sortOrder": 20, "status": "disabled" }`
- 响应：`CategoryView`（含子树）
- 错误 / 规则：
  - `4006` 不存在；`direction` / `parentId` 不可改（传了不同值 → `1019`；要换维度请新建 + 停用旧类）；
  - 改名：同父下重名 → `5002`；改名不改 `id`，历史流水快照不变；写 `ledger_event(category.rename)`；
  - `status`：`active ↔ disabled`，停用后新流水不可选（`1006`），历史流水与统计不受影响；写 `ledger_event(category.disable / category.enable)`。

### 2.4 `POST /api/ledgers/{ledgerId}/categories/apply-template`

- 权限：`账本: category.write`
- 请求：`{ "templateKey": "family_default" }`
- 响应：`{ "created": 28, "skipped": 0 }`
- 错误：`4011` 模板不存在；归档 `3008`。
- 规则：按方向 + 父路径 + 名称查重，已存在的路径跳过（不覆盖、不改色）；新建节点用新 ULID；可多次调用（幂等幂等：第二次 `created=0`）；写 `ledger_event(action='category.create', after={templateKey, created, skipped})`。

---

## 3. 标签（账本级）

### 3.1 `GET /api/ledgers/{ledgerId}/tags`

- 权限：`账本: 成员`
- 响应：`TagView[]`（有效行，按 `createdAt ASC`）

### 3.2 `POST /api/ledgers/{ledgerId}/tags`

- 权限：`账本: tag.write`
- 请求：`{ "name": "加班", "color": "#3366FF" }`
- 响应：`TagView`
- 错误：`1004` 名称 >24；`5002` 有效重名。
- 写 `ledger_event(tag.create)`。

### 3.3 `PATCH /api/ledgers/{ledgerId}/tags/{tagId}`

- 权限：`账本: tag.write`
- 请求：`{ "name": "出差", "color": "#00AA88" }`（至少一项）
- 响应：`TagView`
- 错误：`4006` 不存在；`5002` 重名；`1004` 超长。
- 写 `ledger_event(tag.rename)`。历史流水的标签快照不变。

### 3.4 `DELETE /api/ledgers/{ledgerId}/tags/{tagId}`

- 权限：`账本: tag.write`
- 响应：`200 null`
- 错误：`4006` 不存在（已删除同样 `4006`）。
- 规则：`deleted_seq = 删除时刻`（逻辑删除）；写 `ledger_event(tag.delete)`；历史流水快照与筛选使用快照，不受影响。

---

## 4. 账户（账本级）

### 4.1 `GET /api/ledgers/{ledgerId}/accounts`

- 权限：`账本: 成员`
- 查询：`status?` ∈ `active|disabled|deleted|all`（缺省 = 非已删除：`active` + `disabled`；`all` 含 `deleted`）
- 响应：`AccountView[]`（按 `createdAt ASC`；写/记账页通常取缺省）

### 4.2 `POST /api/ledgers/{ledgerId}/accounts`

- 权限：`账本: account.write`
- 请求：`{ "name": "招行储蓄卡", "type": "bank", "tailNo": "1234", "currency": "CNY", "creditLimit": null, "remark": null, "openingAmount": 1234500, "openingDate": "2026-12-19" }`
- 响应：`{ "account": AccountView, "openingRecord": RecordView | null }`
- 错误 / 规则：
  - `type ∈ {bank, credit_card, cash, third_party, other}`；`creditLimit` 仅 `credit_card` 可填（其他类型填了 → `1001`），须 >0 或 null；`tailNo` 4 位数字或 null（`1017`）；`name` ≤32（`1004`）；
  - `openingAmount` 可空 / 0（= 不录期初，`openingRecord=null`）；非 0 时同事务写一笔 `opening(account)`：`amount = |openingAmount|`，`>0` 记 `to_account_id=account`、`<0` 记 `from_account_id=account`，`business_date = openingDate ?? 今天`（`1003` 越界）；**期初可为负（信用卡欠款）**；
  - 币种 V1 只接受 `CNY`（其他 `1001`）；写 `ledger_event(account.create)`（同一事务内、在追加链之后）。

### 4.3 `GET /api/ledgers/{ledgerId}/accounts/{accountId}`

- 权限：`账本: 成员`
- 响应：`AccountView`
- 错误：`4003` 不存在（`deleted` 也按不存在返回）。

### 4.4 `PATCH /api/ledgers/{ledgerId}/accounts/{accountId}`

- 权限：`账本: account.write`
- 请求（至少一项）：`{ "name": "...", "tailNo": "5678", "creditLimit": 5000000, "remark": "...", "status": "disabled" }`
- 响应：`AccountView`
- 错误 / 规则：
  - `4003` 不存在或已删除（`deleted` 终态）；传 `type` / `currency` 不同值 → `1019`；
  - `creditLimit` 仅信用卡（`1001`）；改额度写 `ledger_event(account.credit_limit, before/after={creditLimit})`；`creditLimit` 不进余额公式；
  - `status` 仅 `active ↔ disabled`（其他值 → `1005`；当前已 `deleted` → `4003`）；写 `ledger_event(account.status)`；
  - 改名 / 尾号 / 备注写 `ledger_event(account.update)`。

### 4.5 `DELETE /api/ledgers/{ledgerId}/accounts/{accountId}`

- 权限：`账本: account.write`
- 响应：`200 null`
- 错误：`4003` 不存在 / 已删除；**`409/5006` 当前链投影余额 ≠ 0**（提示先还清 / 转出 / 调整到 0）；`5007`？不适用。
- 规则：先校验投影 `balance == 0`，再 `status='deleted'`、`deleted_seq=删除时刻`；写 `ledger_event(account.status, before={status}, after={status:'deleted'})`；不改任何流水/快照。

### 4.6 `POST /api/ledgers/{ledgerId}/accounts/{accountId}/opening`

- 权限：`账本: account.write`
- 请求：`{ "amount": -50000, "businessDate": "2026-12-19" }`
- 响应：`{ "account": AccountView, "record": RecordView }`
- 错误 / 规则：
  - `4003` 不存在 / 已删除；`amount == 0` → `1002`；
  - 该账户已存在有效 `opening(account)` → `409/5007`（`V1` 每账户最多一笔；冲红后重记由记账修改接口完成）；
  - 生成一笔 `opening(account)`：`amount = |传入|`，`>0` → `to_account_id`，`<0` → `from_account_id`；`business_date = businessDate ?? 今天`（`1003`）；`remark` 固定写「期初建账」；写链；返回记录。
  - 用途：账本启用后新增账户、或从未录期初的已有账户补录。

---

## 5. 资产（账本级）

> 一个资产只买一次（**只卖不买**，D19/D60）；加仓同一产品请新建资产。

### 5.1 `GET /api/ledgers/{ledgerId}/assets`

- 权限：`账本: 成员`
- 查询：`assetType?`（`wealth|stock|bond|property|other`）、`status?`（`holding|matured|sold|disposed`，缺省全部）、`includeDeleted?`（默认 `false`，仅 owner 可传 `true`）
- 响应：`AssetView[]`，排序：`status='holding'` 优先，其后按 `endDate ASC`（null 最后）、`createdAt ASC`（前端对 `endDate` 在 7 天内的高亮）。

### 5.2 `POST /api/ledgers/{ledgerId}/assets`

- 权限：`账本: asset.write`
- 请求：
  ```json
  { "name": "稳健理财A", "assetType": "wealth", "code": null, "costAmount": 1000000,
    "totalUnits": 100, "unitLabel": "份", "startDate": "2026-01-01", "endDate": "2027-01-01",
    "expectedReturn": 50000, "accountId": "付款账户id", "businessDate": "2026-12-19",
    "excludeFromNetWorth": false, "remark": null }
  ```
- 响应：`{ "asset": AssetView, "record": RecordView }`
- 错误 / 规则：
  - `assetType ∈ {wealth, stock, bond, property, other}`；`costAmount > 0`（`<=0` → `1002`）；`totalUnits > 0`（`1011`）；`name` ≤40（`1004`）；`unitLabel` ≤8（缺省 `份`）；
  - `accountId` 必填且为有效（非 disabled/deleted）账户（`1020` / `1006`）——买入必须从某个支付账户流出；
  - `businessDate` = 买入日（缺省今天；`1003`）；
  - 同事务：插 `asset`（`status='holding'`）→ 追加一笔 `transfer(account_asset)`（`from_account_id=accountId`、`to_account_id=null`、`asset_id`、`units=totalUnits`、`amount=costAmount`、`business_date`、`remark=asset.remark`）→ 写链 → `ledger_event(asset.create)`；
  - 之后对该资产调用 `POST /assets` 或任何追加买入路径均不存在（无接口）。

### 5.3 `GET /api/ledgers/{ledgerId}/assets/{assetId}`

- 权限：`账本: 成员`
- 响应：`AssetView`；`4004` 不存在。

### 5.4 `PATCH /api/ledgers/{ledgerId}/assets/{assetId}`

- 权限：`账本: asset.write`
- 请求（至少一项）：`{ "name": "...", "code": "...", "startDate": "...", "endDate": "...", "expectedReturn": 0, "excludeFromNetWorth": true, "remark": "...", "status": "matured" }`
- 响应：`AssetView`
- 错误 / 规则：
  - `4004` 不存在；`costAmount` / `totalUnits` / `accountId` 不可改（传了不同值 → `1019`）；
  - `excludeFromNetWorth` 只改展示开关（不影响链、快照、统计页财产视图），写 `ledger_event(asset.update, before/after={excludeFromNetWorth})`；
  - `status` 允许：`holding → matured|disposed`；`matured → disposed|sold`；置 `sold` 要求 `remainingUnits == 0`（否则 `5008`）；任何状态不可回 `holding`（`5008`）；`sold/disposed` 为终态，对它们提取 → `5008`；
  - 其他字段修改写 `ledger_event(asset.update)`。

### 5.5 `POST /api/ledgers/{ledgerId}/assets/{assetId}/extract`

- 权限：`账本: asset.write`
- 请求：`{ "units": 10, "receivedAmount": 120000, "businessDate": "2026-12-19", "accountId": "收款账户id?", "diffCategoryId": "投资损益类别id?", "remark": "赎回" }`
- 响应：`{ "asset": AssetView, "transferRecord": RecordView, "diffRecord": RecordView | null }`
- 错误 / 规则：
  - `4004` 不存在；资产 `status != 'holding'` → `5008`；`units <= 0` 或 `units > remainingUnits` → `1011`；`receivedAmount < 0` → `1002`；`businessDate` 越界 → `1003`；
  - 收款账户：`accountId ?? asset.accountId`；必填（都没有 → `1020`）且须有效（`1006`）；
  - 成本：`cost = (units == remainingUnits) ? remainingCost : HALF_UP(costAmount * units / totalUnits)`，且 `cost ≤ remainingCost`；`remainingCost = costAmount − Σ有效 transfer(asset_account).amount`；
  - 同事务追加两笔（同 `asset_id`、同 `business_date`、同 `operation_id`，各自 `logical_record_id`）：
    1. `transfer(asset_account)`：`amount = cost`、`units = units`、`to_account_id = 收款账户`、`from_account_id = null`；
    2. `diff = receivedAmount − cost`：`>0` → `income(amount=diff, categoryId=diffCategoryId?)`；`<0` → `expense(amount=|diff|, special_flag='investment_loss', categoryId=diffCategoryId?)`；`=0` 不生成（`diffRecord=null`）。差额记录账户方向：`income → to_account_id=收款账户`、`expense → from_account_id=收款账户`；类别可空（不传则统计归「未分类」，见 records.md）。
  - 提取后 `remainingUnits == 0` → `asset.status='sold'`，写 `ledger_event(asset.update)`；
  - `remark` 仅写入调拨记录（差额记录 remark 固定「投资收益 / 投资亏损」）。

---

## 6. 负债（账本级）

> 还款（本息三口径）走 [records.md](records.md) 的 `POST /records`（`businessType='expense'` + `liabilityId` + `principalAmount` / `interestAmount`），不在本文件重复。

### 6.1 `GET /api/ledgers/{ledgerId}/liabilities`

- 权限：`账本: 成员`
- 查询：`status?` ∈ `active|settled`（缺省全部）
- 响应：`LiabilityView[]`（按 `createdAt ASC`；`remainingPrincipal` 为链投影）

### 6.2 `POST /api/ledgers/{ledgerId}/liabilities`

- 权限：`账本: liability.write`
- 请求：
  ```json
  { "name": "房贷", "liabilityType": "mortgage", "principal": 100000000,
    "mode": "opening", "accountId": null, "ownerUserId": null,
    "startDate": "2025-01-01", "endDate": "2055-01-01",
    "businessDate": "2026-12-19", "remark": null }
  ```
- 响应：`{ "liability": LiabilityView, "record": RecordView }`
- 错误 / 规则：
  - `liabilityType ∈ {mortgage, car_loan, credit_loan, other}`；`principal > 0`（`1002`）；`mode ∈ {opening, borrow}`（`1005`）；`businessDate` 缺省今天（`1003`）；
  - `mode='opening'`（存量贷款）：同事务写 `opening(opening_kind='liability', liability_id, amount=principal)`，不涉及账户（`accountId` 可为空，仅作展示关联）；
  - `mode='borrow'`（新借入）：`accountId` 必填且有效（放款入账账户；缺失 `1020`，无效 `1006`）→ 同事务写 `transfer(external_in, to_account_id=accountId, liability_id, amount=principal)`；
  - `liability.initial_principal = principal`，`status='active'`；写链；写 `ledger_event(liability.create)`；
  - 两种模式 `record.amount == initial_principal`（审计校验：`initial_principal = Σ opening(liability) + Σ external_in`，见 schema §5.4）。

### 6.3 `GET /api/ledgers/{ledgerId}/liabilities/{liabilityId}`

- 权限：`账本: 成员`
- 响应：`LiabilityView`；`4005` 不存在。

### 6.4 `PATCH /api/ledgers/{ledgerId}/liabilities/{liabilityId}`

- 权限：`账本: liability.write`
- 请求（至少一项）：`{ "name": "...", "liabilityType": "car_loan", "accountId": "...", "ownerUserId": "...", "startDate": "...", "endDate": "...", "remark": "..." }`
- 响应：`LiabilityView`
- 错误 / 规则：
  - `4005` 不存在；`principal` / `initialPrincipal` / `status` 不可手动改（传了不同值 → `1019`；`settled` 由还款把剩余本金归 0 时自动写入 + `ledger_event(liability.settle)`）；
  - `accountId`（展示关联）须为有效账户（`1006`）；`ownerUserId` 须为当前账本 active 成员（`1006`）；
  - 写 `ledger_event(liability.update)`。
