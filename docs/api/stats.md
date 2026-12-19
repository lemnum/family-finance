# API · stats（首页 / 统计 / 预算对比 / 配置事件 / 链校验）

> 总则见 [README.md](README.md)。本文件 9 个接口，全部 `账本: 成员` 可读（无独立权限点；审计者同）。
> 一切数字**从链上记录投影求和**（schema §5），不读缓存事实列；按 `business_date` 归期（D38）。
> 公共筛选对象 **`StatsFilter`**：`dateFrom?`、`dateTo?`（`business_date` 闭区间）、`ownerUserId?`（成员 userId 或 `public`）、`categoryId?`（默认含子树，`includeSubcategories=false` 仅末级）、`tagId?`、`accountId?`、`assetId?`。只作用于 `income` / `expense` / `refund` 三类有效流水（调拨 / 期初 / 调整永不进收支）。

## 0. 计算口径（与 schema §5.5 / §5.6 一致）

```
有效行 = 当前有效态记录（不被有效 reversal 指向的 normal/correction）
income(G)            = Σ income.amount                                    （G 内）
expenseCash(G)       = Σ expense.amount − Σ refund.amount                 （现金流全额，默认）
expenseAccounting(G) = Σ [ expense 有 liability_id ? COALESCE(interest_amount,0) : amount ] − Σ refund.amount
expense(G)           = expenseBasis 为 cash（默认）取 expenseCash，为 accounting 取 expenseAccounting
net(G)               = income(G) − expense(G)
refundTotal(G)       = Σ refund.amount
principalPortion(G)  = Σ expense(liability_id != null) COALESCE(principal_amount, amount − COALESCE(interest_amount,0))
interestPortion(G)   = Σ expense(liability_id != null) COALESCE(interest_amount, 0)
investmentLoss(G)    = Σ expense.special_flag='investment_loss' 的 amount（已含在 expenseCash 中，仅单独列示）
```

- 退款以自身 `business_date` 归期，作支出抵减，**不计收入**；退款类别继承原单，按类别筛选时同组抵减。
- 预算实际：**始终现金流全额**（不看 `expenseBasis`）；父子独立、不自动汇总。
- 首页财产用 `exclude_from_net_worth` 排除；`stats/property` 用完整口径不排除。
- 补记：`created_at` 的 `Asia/Shanghai` 日期晚于 `business_date` 视为补记。

---

## 1. `GET /api/ledgers/{ledgerId}/home`（首页汇总）

- 权限：`账本: 成员`
- 查询：`month?`（`YYYY-MM`，缺省当前月）
- 响应：
  ```json
  {
    "month": "2026-12",
    "income": 1500000, "expense": 432000, "net": 1068000,
    "principalPortion": 300000, "interestPortion": 220000,
    "refundTotal": 2000, "investmentLoss": 5000,
    "property": { "activeTotal": 5234500, "illiquidTotal": 1000000,
                  "liabilityTotal": 98000000, "netWorth": -91765500, "totalAssets": 6234500 },
    "pendingCount": 2,
    "pendings": [ "PendingView（最多 5 条，businessDate ASC）" ],
    "dueSoon": [ "PendingView（businessDate ≤ 今天+7 天，最多 5 条）" ],
    "budgetAlerts": [ { "categoryId": "01J...", "categoryName": "餐饮",
                        "budgetAmount": 100000, "actualAmount": 120000, "exceeded": true } ],
    "recentRecords": [ "RecordView（当前有效，seq DESC，最多 5 条）" ],
    "generatedAt": 1766121600000
  }
  ```
- 规则：
  - `income/expense/net/refundTotal/principalPortion/interestPortion/investmentLoss` 为 `month` 整月、无其他筛选的数值（`expense` 按现金流全额）；
  - `property`：`activeTotal` = 非 deleted 账户余额合计（含 disabled）；`illiquidTotal` = `status IN ('holding','matured')` 且未删除资产的 `remainingCost` 合计且**排除 `exclude_from_net_worth=true`**；`liabilityTotal` = 各负债 `remainingPrincipal` 合计；`totalAssets = activeTotal + illiquidTotal`；`netWorth = totalAssets − liabilityTotal`；
  - `pendings` / `dueSoon` 取 `pending` + `frozen` 的活跃待办；`budgetAlerts` 取该月已超支（`actual > budget`）的预算行（支出按现金流全额、收入按收入）；无则 `[]`；
  - 无任何数据时各数值为 0 / 空数组，不报错。

---

## 2. `GET /api/ledgers/{ledgerId}/stats/summary`

- 权限：`账本: 成员`
- 查询：`StatsFilter` + `expenseBasis?`（`cash` 默认 | `accounting`）
- 响应：
  ```json
  {
    "range": { "from": "2026-12-01", "to": "2026-12-31" },
    "expenseBasis": "cash",
    "income": 1500000, "expense": 432000, "net": 1068000,
    "expenseCash": 432000, "expenseAccounting": 220000,
    "refundTotal": 2000,
    "principalPortion": 300000, "interestPortion": 220000,
    "investmentLoss": 5000,
    "recordCount": 86, "backfillCount": 3
  }
  ```
- 规则：公式见 §0；`range` 回显生效的 `dateFrom/dateTo`（未传为 null 表示全量）；`recordCount` = 筛选范围内有效 `income/expense/refund` 行数；`backfillCount` 其中补记的行数；`expenseAccounting` 恒返回（方便前端展示旁注对比）。
- 错误：`1003` 日期格式错 / `dateFrom > dateTo`（`1018`）；`1005` `expenseBasis` 非法；`1018` 分页无关参数错误。

---

## 3. `GET /api/ledgers/{ledgerId}/stats/by-category`

- 权限：`账本: 成员`
- 查询：`StatsFilter` + `direction?`（`expense` 默认 | `income`）+ `expenseBasis?`（仅 `direction=expense` 生效）
- 响应：
  ```json
  { "direction": "expense", "expenseBasis": "cash", "total": 432000,
    "items": [
      { "categoryId": "01J...", "name": "外卖", "path": "餐饮/外卖", "color": "#FF8800",
        "direction": "expense", "amount": 122000, "refundAmount": 2000,
        "netAmount": 120000, "ratio": 0.2777, "recordCount": 21 },
      { "categoryId": null, "name": "未分类", "path": "未分类", "color": null,
        "direction": "expense", "amount": 5000, "refundAmount": 0,
        "netAmount": 5000, "ratio": 0.0116, "recordCount": 1 }
    ] }
  ```
- 规则：
  - 按**末级类别**聚合（多级树由前端按 `GET /categories` 汇总）；`netAmount`：expense = `amount − refundAmount`（`amount` 按 `expenseBasis`），income = `amount`；
  - `ratio = netAmount / total`（小数，四位以内）；`total = Σ netAmount`；`items` 按 `netAmount DESC, name ASC`；
  - `categoryId=null` 行收集无类别记录（如资产提取差额未选类别）；
  - 过滤 `categoryId` + `includeSubcategories=true` 时只返回该子树内类别；`refund` 的类别必与原单一致，因此按类别筛选时自动同组抵减。

---

## 4. `GET /api/ledgers/{ledgerId}/stats/trend`

- 权限：`账本: 成员`
- 查询：`StatsFilter` + `granularity?`（`month` 默认 | `day`）+ `expenseBasis?`
  - `granularity=day` 时 `dateFrom` 与 `dateTo` 必填且跨度 ≤ 366 天（`1018`）；
  - `granularity=month` 时缺省 `dateFrom/dateTo` = 最近 12 个自然月（含当月）；跨度 > 60 个月 `1018`。
- 响应：
  ```json
  { "granularity": "month", "expenseBasis": "cash",
    "points": [ { "key": "2026-11", "income": 1500000, "expense": 400000, "net": 1100000 },
                { "key": "2026-12", "income": 1500000, "expense": 432000, "net": 1068000 } ] }
  ```
- 规则：`key` 格式与粒度一致（`YYYY-MM` / `YYYY-MM-DD`）；**区间内无数据的周期补 0**（连续序列，按 key 升序）；每个点按 §0 的 `income / expense / net` 口径；`expense` 按 `expenseBasis`。

---

## 5. `GET /api/ledgers/{ledgerId}/stats/by-owner`

- 权限：`账本: 成员`
- 查询：`StatsFilter` + `expenseBasis?`
- 响应：
  ```json
  { "expenseBasis": "cash",
    "items": [ { "ownerUserId": null, "ownerName": "公共支出", "income": 0,
                 "expense": 210000, "net": -210000, "recordCount": 30 },
               { "ownerUserId": "01J...", "ownerName": "小明", "income": 1500000,
                 "expense": 222000, "net": 1278000, "recordCount": 56 } ] }
  ```
- 规则：按 `owner_user_id` 分组（`null` 归「公共支出」）；`income` / `expense` 均按 §0 且应用 `expenseBasis`；`net = income − expense`；按 `expense DESC, ownerName ASC`；`ownerName` 取当前成员昵称 / 用户名（非快照——排行是当前视图）。

---

## 6. `GET /api/ledgers/{ledgerId}/stats/property`（财产视图）

- 权限：`账本: 成员`
- 响应：
  ```json
  {
    "activeTotal": 5234500,
    "accounts": [ { "id": "01J...", "name": "招行储蓄卡", "type": "bank", "balance": 5234500 } ],
    "illiquidTotal": 1100000,
    "assets": [ { "id": "01J...", "name": "稳健理财A", "assetType": "wealth",
                  "remainingUnits": 90, "totalUnits": 100, "remainingCost": 900000,
                  "excludeFromNetWorth": false } ],
    "liabilityTotal": 98000000,
    "liabilities": [ { "id": "01J...", "name": "房贷", "liabilityType": "mortgage",
                       "remainingPrincipal": 98000000 } ],
    "netWorth": -91655500,
    "generatedAt": 1766121600000
  }
  ```
- 规则：
  - **完整口径**：不应用 `exclude_from_net_worth`（与首页不同）；
  - `activeTotal` = 非 `deleted` 账户余额合计；`illiquidTotal` = `status IN ('holding','matured')` 且未删除资产的 `remainingCost` 合计；`liabilityTotal` = 各负债 `remainingPrincipal` 合计；`netWorth = activeTotal + illiquidTotal − liabilityTotal`；
  - `accounts` 含 `active` + `disabled`（不含 `deleted`）；`assets` / `liabilities` 含未删除且 `remainingCost>0` / `remainingPrincipal>0` 的行；空列表返回 `[]`。

---

## 7. `GET /api/ledgers/{ledgerId}/stats/budget-vs-actual`

- 权限：`账本: 成员`
- 查询（必填）：`periodType`（`month|year`）、`periodKey`（`YYYY-MM` / `YYYY`）；可选 `direction`（过滤方向）
- 响应：
  ```json
  { "periodType": "month", "periodKey": "2026-12",
    "items": [
      { "budgetId": "01J...", "direction": "expense", "categoryId": null, "categoryName": null,
        "parentCategoryId": null, "budgetAmount": 300000, "actualAmount": 332000,
        "diff": 32000, "ratio": 1.1067, "exceeded": true },
      { "budgetId": "01J...", "direction": "expense", "categoryId": "01J...", "categoryName": "餐饮",
        "parentCategoryId": null, "budgetAmount": 100000, "actualAmount": 120000,
        "diff": 20000, "ratio": 1.2, "exceeded": true }
    ] }
  ```
- 规则：
  - 只列该周期已有的预算行（`direction` 可过滤）；`actualAmount`：支出预算 = 该周期内该类别（`categoryId=null` 为全部支出，非空为**该类别含子树**）的 **支出净额** = `Σ expense.amount − Σ refund.amount`（**现金流全额，不切会计口径**）；收入预算 = 该周期收入合计；
  - `diff = actualAmount − budgetAmount`；`ratio = budgetAmount > 0 ? actualAmount / budgetAmount : null`；`exceeded = actualAmount > budgetAmount`；
  - **父子独立**：每行只与自己预算比较；「子超父标黄」由前端用 `parentCategoryId` 对照父行 `exceeded` 判断（子行超支且父行未超支 → 黄）；
  - `categoryName` 取当前类别名（`categoryId=null` 时为 null，表示该方向总预算）；预算行不存在 → 返回空 `items`（不报错）。
- 错误：`1014` 参数缺失或格式错。

---

## 8. `GET /api/ledgers/{ledgerId}/events`（配置事件时间线）

- 权限：`账本: 成员`（审计者同）
- 查询：`targetType?`、`targetId?`、`from?`、`to?`（`created_at` 毫秒区间）、`page`、`size`
- 响应：`Page<EventView>`
  ```json
  { "id": "01J...", "action": "category.rename", "actorUserId": "01J...", "actorName": "小明",
    "targetType": "category", "targetId": "01J...",
    "before": { "name": "外卖" }, "after": { "name": "外卖餐" }, "createdAt": 1766121600000 }
  ```
- 规则：
  - 只返回 `ledger_event`（**配置层**：成员 / 邀请 / 角色权限矩阵 / 类别 / 标签 / 账户状态与额度 / 资产更新 / 负债结清 / 账本设置 / 用户改名等）；
  - **绝不包含** `plan` / `plan_preset` / `pending` / `budget` 的变更（它们不写事件）；也不包含平台侧动作（在 `sys_admin_log`）；
  - 按 `createdAt DESC, id DESC`；`from > to` → `1018`。

---

## 9. `POST /api/ledgers/{ledgerId}/audit/verify`（链完整性校验）

- 权限：`账本: 成员`
- 请求：`{ "fromSeq": 1 }`（可空，默认 1；须为 `0..chain_head_seq` 的整数，否则 `1018`）
- 响应：
  ```json
  { "ok": true, "checkedFromSeq": 1, "checkedToSeq": 42, "totalRecords": 42,
    "headSeq": 42, "headHash": "8f3c...", "firstBrokenSeq": null,
    "message": "链完整", "verifiedAt": 1766121600000 }
  ```
- 规则：
  - 逐条重算：按 `seq` 升序读 `record`，按 schema §3.3 规则从列值重算 `content_json` 与 `hash`，核对 `hash` 与 `prev_hash`（首条 `prev_hash = SHA256(utf8(ledgerId))`，`fromSeq>1` 时首条 `prev_hash` 必须等于 `seq=fromSeq-1` 的 `hash`）；
  - 核对链尾：最后一条 `seq == ledger.chain_head_seq` 且 `hash == ledger.chain_head_hash`；链为空时 `headSeq=0`、`headHash=SHA256(utf8(ledgerId))`；
  - 任一不符：`ok=false`、`firstBrokenSeq=第一个出错的 seq`、`message` 指明原因（hash 不匹配 / prev 断裂 / 链尾不一致）；
  - 只读、无写入、不写事件；归档账本仍可校验；大账本可能耗时（V1 全量重算，前端转圈；`fromSeq` 可做分段校验）。
