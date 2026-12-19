# API · plan-budget（长期计划 / 按期预设 / 唯一待办 / 预算）

> 总则见 [README.md](README.md)。本文件 17 个接口。
> 权限：`账本: 成员` 可读；写操作 `账本: plan.write`（计划 / 预设 / 待办）与 `账本: budget.write`（预算）；归档账本写 → `403/3008`。
> **计划层（`plan` / `plan_preset` / `pending` / `budget`）的任何变更不写 `ledger_event`、不进链、审计页不可见**；已入账流水是快照，改计划不追溯历史。
> 核心模型：每系列**任一时刻最多一条活跃待办**（`pending` / `frozen`）；确认或跳过后才生成下一条；该期有 `plan_preset` 则覆盖，否则从上一笔继承（含金额）。

## 0. 视图

**`PlanView`**
```json
{ "id": "01J...", "name": "房贷", "direction": "expense", "period": "month",
  "totalPeriods": 360, "periodNo": 13, "occurrenceNo": 13, "status": "active",
  "pausedAt": null, "remindEnabled": true,
  "createdAt": 1766121600000, "updatedAt": 1766121600000,
  "currentPending": { "...": "PendingView 或 null" } }
```
- `periodNo`：**当前期号 = 当前待办期号**（有期号系列非空；无期号系列恒 `null`）；不存"下期期号"，也不另建 `currentPeriod` 字段。
- `occurrenceNo`：内部游标，与当前待办的 `occurrenceNo` 对应。

**`PresetView`**
```json
{ "id": "01J...", "planId": "01J...", "periodNo": 12, "occurrenceNo": null,
  "amount": 520000, "categoryId": "01J...", "accountId": "01J...", "ownerUserId": null,
  "tagIds": ["01J..."], "remark": "利率调整后", "liabilityId": "01J...",
  "principalAmount": 300000, "interestAmount": 220000,
  "clearedFields": [], "updatedAt": 1766121600000 }
```
- `periodNo` 与 `occurrenceNo` **恰有其一非空**：有期号系列用前者（目标期号），无期号系列用后者（目标序号）。
- 字段为 `null` = 不覆盖（继承上一笔）；要清空继承值须把字段名写进 `clearedFields`（允许：`tags`、`account_id`、`owner_user_id`、`remark`、`liability_id`、`principal_amount`、`interest_amount`、`category_id`；**不允许清空 `amount`**）。

**`PendingView`**
```json
{ "id": "01J...", "ledgerId": "01J...", "planId": "01J...", "planName": "房贷",
  "direction": "expense", "occurrenceNo": 13, "periodNo": 13,
  "businessDate": "2027-01-15", "amount": 520000,
  "categoryId": "01J...", "categoryName": "房贷", "accountId": "01J...", "accountName": "招行卡",
  "ownerUserId": null, "ownerName": null, "tagIds": [], "remark": null,
  "liabilityId": "01J...", "principalAmount": 300000, "interestAmount": 220000,
  "status": "pending",
  "source": { "usedPreset": false, "presetId": null,
              "inheritedFromRecordId": "01J...", "inheritedFromPendingId": null },
  "createdAt": 1766121600000, "updatedAt": 1766121600000 }
```
`source` 仅用于界面展示「取值来源」（该期预设 / 继承上一笔 / 首期跳过沿用）；`status ∈ {pending, frozen, confirmed, skipped}`；已删除的待办不出现在任何列表。

**`BudgetView`**：`{ "id", "periodType": "month", "periodKey": "2026-12", "direction": "expense", "categoryId": null, "amount": 300000 }`

---

## 1. 长期计划（系列头）

### 1.1 `GET /api/ledgers/{ledgerId}/plans`

- 权限：`账本: 成员`
- 查询：`status?` ∈ `active|paused|ended`（缺省全部，未删除）
- 响应：`PlanView[]`（含 `currentPending`；按 `createdAt ASC`）

### 1.2 `POST /api/ledgers/{ledgerId}/plans`

- 权限：`账本: plan.write`
- 请求：
  ```json
  { "name": "房贷", "direction": "expense", "period": "month",
    "periodNo": 1, "occurrenceNo": 1, "totalPeriods": 360, "remindEnabled": true,
    "first": { "amount": 520000, "businessDate": "2027-01-15", "categoryId": "01J...",
               "accountId": "01J...", "ownerUserId": null, "tagIds": [],
               "remark": null, "liabilityId": "01J...", "principalAmount": 300000,
               "interestAmount": 220000 } }
  ```
- 响应：`{ "plan": PlanView, "pending": PendingView }`
- 错误 / 规则：
  - `name` ≤32（`1004`）；`direction ∈ {income, expense}`、`period ∈ {month, quarter, year}`（`1005`）；`periodNo` 可空（无期号系列如工资/年险），非空须 >0；`occurrenceNo` 缺省 1 须 >0；`totalPeriods` 可空，非空须 >0（`1013`）；`periodNo > totalPeriods` → `1013`；
  - `first` 必填：`first.amount > 0`（`1002`）；`first.businessDate` 合法（`1003`）；若给 `categoryId` 须与 `direction` 同方向（`1012`）；账户/负债/归属人/标签校验同记账（`1006`）；本息规则同 records §0（`1009`）；
  - 同事务：插 `plan`（`status='active'`，`occurrence_no=1`，`period_no=入参 periodNo`）→ 生成**首条待办**（`occurrence_no=1`、`period_no=plan.period_no`、`direction`、`first` 各字段、`status='pending'`，`source.usedPreset=false`）→ 部分唯一索引兜底「每系列一条活跃待办」；
  - 不写 `ledger_event`。

### 1.3 `GET /api/ledgers/{ledgerId}/plans/{planId}`

- 权限：`账本: 成员`
- 响应：`PlanView`；`4007` 不存在。

### 1.4 `PATCH /api/ledgers/{ledgerId}/plans/{planId}`

- 权限：`账本: plan.write`
- 请求（至少一项）：`{ "name": "...", "period": "quarter", "totalPeriods": 120, "periodNo": 14, "occurrenceNo": 14, "remindEnabled": false }`
- 响应：`PlanView`
- 错误 / 规则：
  - `4007` 不存在；`status='ended'` → `5005`（已结束只读）；
  - `name` ≤32；`period` 改变只影响**之后**生成待办时的日期推进，不重算已有待办日期；
  - `totalPeriods`：null 或 >0，且不得小于当前 `periodNo`（`1013`）；
  - **手动校正游标**：`periodNo` 只能在「有期号 ↔ 有期号」内改（原为 null 传数字 / 原为数字传 null → `1013`，无期号系列改 `occurrenceNo` 即可）；`occurrenceNo` 须 >0 且不得与已有待办冲突（`5002`）；`periodNo > totalPeriods` → `1013`；
  - 游标变动若存在当前未确认待办（`pending` / `frozen`），**同步改它的 `period_no` / `occurrence_no`**（不改金额、日期等内容）；已入账流水一律不动；
  - 不写 `ledger_event`；返回更新后的 `PlanView`。

### 1.5 `POST /api/ledgers/{ledgerId}/plans/{planId}/pause`

- 权限：`账本: plan.write`
- 响应：`PlanView`
- 错误 / 规则：仅 `active → paused`（其他状态 → `5005`）；`paused_at = now`；当前 `pending` 待办 → `frozen`（日期/游标冻结，不推进）；不写事件。

### 1.6 `POST /api/ledgers/{ledgerId}/plans/{planId}/resume`

- 权限：`账本: plan.write`
- 响应：`PlanView`
- 错误 / 规则：
  - 仅 `paused → active`（否则 `5005`）；`paused_at = null`；
  - 冻结待办原到期日 `d0`，求最小 `k ≥ 0` 使 `advance(d0, period, k) ≥ 今天`（`advance` 遇月末取月末，见 domain §3）；
  - `pending.occurrence_no += k`；有期号时 `pending.period_no += k`、`plan.period_no` 同步；`plan.occurrence_no` 同步；`pending.business_date = advance(d0, period, k)`；`pending.status='pending'`；
  - **不补生成中间 k 条待办**（暂停期视为跳过）；若新 `periodNo > totalPeriods` → `plan.status='ended'`、该待办 `skipped`（`currentPending=null`）；
  - 不写事件。

### 1.7 `POST /api/ledgers/{ledgerId}/plans/{planId}/end`

- 权限：`账本: plan.write`
- 响应：`PlanView`
- 规则：`active`/`paused` → `ended`（终态，不可逆，`paused_at=null`）；当前活跃待办 → `skipped`；已 `ended` 幂等返回；不写事件。

---

## 2. 按期预设（`plan_preset`）

### 2.1 `GET /api/ledgers/{ledgerId}/plans/{planId}/presets`

- 权限：`账本: 成员`
- 响应：`PresetView[]`（有效行；按 `periodNo` / `occurrenceNo` 升序）

### 2.2 `POST /api/ledgers/{ledgerId}/plans/{planId}/presets`

- 权限：`账本: plan.write`
- 请求：`{ "periodNo": 12, "occurrenceNo": null, "amount": 520000, "categoryId": null, "accountId": null, "ownerUserId": null, "tagIds": null, "remark": "利率调整后", "liabilityId": null, "principalAmount": null, "interestAmount": null, "clearedFields": [] }`
- 响应：`PresetView`
- 错误 / 规则：
  - `periodNo` 与 `occurrenceNo` 恰有其一（`1013`）；且与系列类型一致：`plan.period_no` 非空 → 必须有 `periodNo`、不许 `occurrenceNo`；`plan.period_no` 为空 → 反之（`1013`）；
  - `periodNo > totalPeriods`（若 `totalPeriods` 非空）→ `1013`；`periodNo` / `occurrenceNo` > 0（`1013`）；
  - 同目标已有有效预设 → `409/5002`；
  - `amount` 非空须 ≠0（`1002`）；`categoryId` 必须与 `plan.direction` 同方向（`1012`）；账户/负债/归属人/标签须属于本账本且有效（`1006`）；`clearedFields` ∈ 允许集合且不含 `amount`（`1013`）；`principalAmount`/`interestAmount` 同 records §0 规则（同时给且与 `amount` 冲突 → `1009`）；
  - **可提前维护未来任意期**（当前第 3 期也能先建第 12 期）；修改预设不影响已入账流水与已生成待办；不写事件。

### 2.3 `PUT /api/ledgers/{ledgerId}/plans/{planId}/presets/{presetId}`

- 权限：`账本: plan.write`
- 请求：同 2.2 的字段（**全量替换**：未传或 `null` 的覆盖字段 = 不覆盖 / 继承；目标键 `periodNo`/`occurrenceNo` 不可改，传不同值 → `1019`；`clearedFields` 缺省 `[]`）
- 响应：`PresetView`
- 错误：`4007` 不存在；其余同 2.2。

### 2.4 `DELETE /api/ledgers/{ledgerId}/plans/{planId}/presets/{presetId}`

- 权限：`账本: plan.write`
- 响应：`200 null`
- 错误：`4007` 不存在 / 已删除。
- 规则：`deleted_seq = 删除时刻`（逻辑删除，释放目标键唯一）；已生成待办与已入账流水不受影响；不写事件。

---

## 3. 待办（链外红色流水）

### 3.1 `GET /api/ledgers/{ledgerId}/pendings`

- 权限：`账本: 成员`
- 查询：`planId?`、`status?` ∈ `active`（默认：`pending` + `frozen`）| `pending` | `frozen` | `all`（含 confirmed / skipped）
- 响应：`PendingView[]`（按 `businessDate ASC, occurrenceNo ASC`；不返回 `deleted_seq>0`）
- 用途：首页 / 待办区 / 计划详情。

### 3.2 `PATCH /api/ledgers/{ledgerId}/pendings/{pendingId}`

- 权限：`账本: plan.write`
- 请求（至少一项）：`{ "amount": 530000, "categoryId": "01J...", "accountId": "01J...", "ownerUserId": null, "tagIds": [], "remark": null, "liabilityId": null, "principalAmount": null, "interestAmount": null, "businessDate": "2027-01-20" }`
- 响应：`PendingView`
- 错误 / 规则：
  - `4007` 不存在；状态不是 `pending` → `409/5004`（`frozen` 冻结期不可改、`confirmed`/`skipped` 已结束）；
  - 只影响这一条待办，不改 `plan` / `plan_preset` / 历史流水；
  - 字段校验同记账（金额 >0、日期合法、类别同方向、账户/负债/归属人/标签有效、本息规则）；
  - 不写事件。

### 3.3 `POST /api/ledgers/{ledgerId}/pendings/{pendingId}/confirm`

- 权限：`账本: plan.write`
- 请求：可空；若提供则同 3.2 的字段（**先按覆盖修改本待办，再确认**，同一事务）。
- 响应：`{ "record": RecordView, "nextPending": PendingView | null, "plan": PlanView }`
- 错误 / 规则（同事务）：
  1. `pending` 必须存在且 `status='pending'`（否则 `5004`）；`plan` 必须 `active`（否则 `5005`）；
  2. 校验：`categoryId` 必填（`1020`）；账户需为 `active`（`1006`）；`amount > 0`；本息规则（`1009`）；`businessDate` 合法；
  3. 生成正式流水：`businessType = direction`（`income` / `expense`），`amount`、`businessDate`、`categoryId`、`ownerUserId`、`tagIds`、`remark`、`liabilityId`、`principalAmount`、`interestAmount`、`assetId = null`；`accountId` 按 direction 映射（`expense → fromAccountId`，`income → toAccountId`）；快照带 `planId`、`planDirection = direction`、`occurrenceNo`、`periodNo`；追加链；
  4. `pending.status='confirmed'`，回填 `record_id`、`logical_record_id`；
  5. `generateNext(plan, 刚生成的 record)`：
     - `nextOcc = occurrenceNo + 1`、`nextPeriod = (periodNo != null ? periodNo + 1 : null)`、`nextDate = advance(businessDate, period, 1)`；
     - 若 `totalPeriods != null && nextPeriod != null && nextPeriod > totalPeriods` → `plan.status='ended'`，不再生成（`nextPending=null`）；
     - 查预设：`plan_preset(planId, period_no=nextPeriod)` 或 `(planId, occurrence_no=nextOcc)`（有效行）；
     - 逐字段：`clearedFields` 命中 → 清空（`tags=[]`、`accountId=null`…）；预设非 null → 预设值；否则继承刚生成的 `record` 对应字段（`amount` 必为有效非 0，`categoryId` 继承或预设）；`businessDate = nextDate`（预设不能改日期）；
     - 插入新 `pending(status='pending')`，`source` 标注 `usedPreset/presetId/inheritedFromRecordId`；更新 `plan.occurrence_no=nextOcc`、`plan.period_no=nextPeriod`；
  6. 不写 `ledger_event`。

### 3.4 `POST /api/ledgers/{ledgerId}/pendings/{pendingId}/skip`

- 权限：`账本: plan.write`
- 响应：`{ "skipped": PendingView, "nextPending": PendingView | null, "plan": PlanView }`
- 错误：`4007` 不存在；`409/5004` 状态不是 `pending`。
- 规则（同事务，**不生成流水**）：
  1. `pending.status='skipped'`；
  2. `generateNext`：继承来源 = 本系列**最近一笔已确认的有效流水**；若不存在（首期待办即被跳过）→ 用**被跳过的这条待办**的字段（`categoryId/accountId/ownerUserId/tagIds/remark/liabilityId/principalAmount/interestAmount/amount`）作继承源；`nextDate = advance(被跳过的 businessDate, period, 1)`；预设仍按目标键查并覆盖；
  3. 插入新 `pending`、推进 `plan` 游标；超过 `totalPeriods` → 结束系列（`nextPending=null`）；
  4. 「删除待办」语义与 `skip` 相同（前端删除按钮调本接口）；
  5. 不写 `ledger_event`。

---

## 4. 预算

### 4.1 `GET /api/ledgers/{ledgerId}/budgets`

- 权限：`账本: 成员`
- 查询（必填）：`periodType`（`month|year`）、`periodKey`（`YYYY-MM` 或 `YYYY`）
- 响应：`BudgetView[]`（该周期全部有效行；按 `direction, categoryId` 排序）
- 错误：参数缺失/格式错 → `1014`。预算实际值不在此接口，走 [stats.md](stats.md) §2.7。

### 4.2 `PUT /api/ledgers/{ledgerId}/budgets`

- 权限：`账本: budget.write`
- 请求：
  ```json
  { "periodType": "month", "periodKey": "2026-12",
    "items": [ { "direction": "expense", "categoryId": null, "amount": 300000 },
               { "direction": "expense", "categoryId": "01J...", "amount": 120000 },
               { "direction": "income",  "categoryId": null, "amount": 0 } ] }
  ```
- 响应：`BudgetView[]`（写后该周期的全部有效行）
- 错误 / 规则：
  - `periodType ∈ {month, year}`；`periodKey`：month 为 `YYYY-MM`（01–12），year 为 `YYYY`；不合法 → `1014`；
  - `amount >= 0`（`1014`）；**`amount = 0` 表示清除该预算**（软删该行；无行则忽略）；
  - `categoryId` 非空须存在、属于本账本且方向与 `direction` 一致（`1006` / `1012`）；`categoryId=null` 表示该方向总预算；
  - `items` 内 `(direction, categoryId)` 重复 → `1001`；逐项 upsert `budget`（`(ledger_id, period_type, period_key, direction, IFNULL(category_id,''))` 唯一，冲突则更新 `amount` / `updated_at`；软删后重建为新行）；
  - 父子独立、不自动汇总；**不写 `ledger_event`**；归档 `3008`。
