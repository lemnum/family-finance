# 家庭记账 · 领域模型（V1）

> 依据：需求 `ai_agents/docs/00-需求梳理-家庭记账V1.md`（V2.1 校订版）、表设计 [../db/schema.md](../db/schema.md)、接口契约 [../api/README.md](../api/README.md)  
> 实现：`common:domain`（纯 Kotlin 领域内核）+ `server:application`（Java 21 用例与端口）+ `server:adaptor`（HTTP 入口）+ `server:infrastructure`（JDBC + SQLite 持久化与外部集成）。
> **跨端契约**：`common:api` 是 HTTP/JSON 契约与错误码目录的事实源（Kotlin 契约视图 + `ErrorCodes`，字段与 `docs/api/` 一致）；独立小程序 `miniprogram/` 按同一契约实现；Kuikly `client/*` 仍为占位，后续按同一契约迁移。

---

## 1. 统一语言与上下文

| 上下文 | 聚合根 / 实体 | 表 | 职责 |
|---|---|---|---|
| 账号与准入 `account` | `SysUser`（聚合根）、`UserIdentity`、`RegistrationInvite`、`LoginSession`、`SmsCode`、`Captcha`（内存临时） | `sys_user`、`sys_user_identity`、`sys_user_role`、`sys_user_capability`、`user_pref`、`registration_invite(_use)`、`login_session`、`sms_code`、`sms_send_log`、`system_config`、`sys_admin_log`、`sys_role`、`sys_permission`、`sys_role_permission` | 谁能进来、登录、系统角色、管理员下限、自举、平台准入 |
| 账本与权限 `ledger` | `Ledger`（聚合根）、`LedgerMember`、`LedgerRole`、`LedgerRoleTemplate`、`LedgerInvite` | `ledger`、`ledger_member`、`ledger_role`、`ledger_role_permission`、`ledger_role_template(_permission)`、`ledger_invite` | 账本生命周期、成员、两维度鉴权、配置授权 |
| 主数据 `master` | `Account`、`Asset`、`Liability`、`Category`、`Tag`、`CategoryTemplate` | `account`、`asset`、`liability`、`category`、`category_template`、`tag` | 账户 / 资产 / 负债 / 类别 / 标签的定义与状态 |
| 流水与链 `record` | `LogicalRecord`（逻辑单据，聚合根）、`Record`（append-only 物理记录）、`RecordChain`（链头） | `record`、`ledger.chain_head_*` | 记一笔、退款、冲红 / 更正 / 删除、hash 链、资产提取、负债还款、余额方向 |
| 长期计划与预算 `plan` | `Plan`（系列头，聚合根）、`PlanPreset`、`Pending`、`Budget` | `plan`、`plan_preset`、`pending`、`budget` | 系列头、按期预设、唯一待办滚动、预算 |
| 审计与投影 `audit` / `projection` | `LedgerEvent`、`Checkpoint`、`ChainVerifier`、各类只读投影 | `ledger_event`、`checkpoint` | 配置留痕、链校验、有效态 / 余额 / 统计 / 首页汇总 |

依赖方向：`adaptor → application.usecase → application.{domain, port}`；`infrastructure` 实现 `port` 与仓储；`common:domain` 零依赖（仅 Kotlin stdlib）；`common:api` 只依赖 `common:domain`（纯数据契约 + 错误码）；`common:business` 只依赖 `common:{domain, shared}`。服务端不引入 Kotlin 业务代码，但直接消费 `common:*` 的 `jvm()` 产物。

---

## 2. 代码结构

**共享内核（Kotlin，`common/`）**

```
common/domain   纯 Kotlin 领域内核（零依赖）
  BusinessDate / Money / Ulid / PlanPeriod / PlanCycle / BudgetPeriod / LedgerPermissions
  CanonicalJson / Sha256 / RecordChain / RecordTypes / MasterRules(Limits) / AssetRules / LoanRules
common/api      HTTP 契约与错误码目录
  ErrorCodes（1xxx–9xxx + httpStatus 映射）、ApiEnvelope / PageResult
  ApiModels（账号/账本/成员）、ApiModelsMaster、ApiModelsRecord、ApiModelsPlan、ApiModelsStats、ApiModelsAdmin
common/business 跨端业务规则
  AuthRules（手机号/用户名/邀请码/密码/昵称）、LedgerRoleRules（角色码与审计者只读）、MoneyInput（元↔分）
```

**服务端（Java，`server:application`）**

```
io.github.lemnum.finance.application
├── domain    服务端语义：ApiException（错误码→HTTP 委托 ErrorCodes）、Body、Core、JsonUtil、Rows、
│             RecordDraft、Security
├── port      SqlGateway（过渡期 SQL 透传）、SmsSender、LookupRepository、CategoryTemplateRepository
└── usecase   用例编排：AccessService、AuthService、AdminService、LedgerService、MasterService、
              RecordService、PlanService、StatsService；支撑类 LookupSupport、RecordSupport、
              TemplateSupport（后两者支撑类只保留编排/校验，SQL 在 infrastructure 仓储实现）
```

约定：
- **一个用例 = 一个 `@Service` 的 `@Transactional` 方法**；跨表事务边界留在 usecase，领域规则（hash 链、周期推进、本息分摊、枚举/限长、资产成本）在 `common:domain`。
- 轻量用例（简单读写、无跨聚合规则）允许「用例 = 编排 + 仓储」，不强行造富领域对象。
- **契约与存储分开**：对外视图字段以 `common:api` + `docs/api/` 为准；服务端当前仍以 `Map<String, Object>`（键名一致）组装响应，后续可平滑切到 `common:api` 映射；行数据统一为小写列名 `Map`，不使用 ORM 实体。
- ID 由 `Core.ulid()`（消费 `Ulid`）生成；时间由 `Core.now()`（UTC 毫秒）提供；`today()` 统一按 `Asia/Shanghai` 折算业务日。
- 平台与账本上下文只通过 ID 引用（`userId`、`ledgerId`、`memberId`），没有物理外键（见 schema §1）。

---

## 3. 通用值对象与规则

| 值对象 | 表示 | 规则 |
|---|---|---|
| `Money` | `long` 分 | 整数运算；`amount != 0`；仅冲红行可为负；展示时前端除 100；**推导除法用四舍五入（HALF_UP）** |
| `BusinessDate` | `LocalDate` / `"YYYY-MM-DD"` | 用户选的日历日，不做时区换算；「今天」「账本启用日」按 `Asia/Shanghai` 取；合法范围 `[账本创建日, 今天]`（后端校验，可回填） |
| `Timestamp` | `Instant` → 毫秒整数 | `created_at` 等操作时间；不参与报表归期（归期只看 `business_date`） |
| `Ulid` | 26 位大写 Crockford | 领域对象创建时由 `IdGenerator` 生成 |
| `Hash` | 64 位小写 hex | SHA-256；规范见 schema §3.3，**字段顺序 = schema §3.1 顺序**（`id` 在前，`reversal_of` 在 `operation_id` 之后，依此类推；逐列不差） |
| `PeriodRule` | 周期 `month`/`quarter`/`year` | `advance(date, period, n)`：月 +n 个月、季 +3n 个月、年 +12n 个月；**遇目标月无该日取月末**（1-31 +1 月 → 2-28/29，闰年 2-29） |
| `Limits` | 常量表 | **快照限长（D16）**：人名 `actor/owner_name_snapshot` ≤32、类别名 ≤32、标签名 ≤24 且单笔 ≤10 个、账户名 ≤32（尾号 4 位）、资产名 ≤40、备注 ≤200；**其他输入**：账本名 / 负债名 / 计划名 ≤32，类别层级 ≤3，昵称 ≤20，用户名 4–20 位 `[a-z][a-z0-9_]{3,19}`，密码 8–64 且含字母+数字，超限一律**拒绝（1004），不截断** |

**快照原则**：`Record` 中所有 `*_snapshot` 字段是**写入瞬间**的值，写入后永不更新；改名 / 停用 / 删除主数据都不回改快照（审计靠快照还原当时）。`tag_snapshots_json` 为 `[{"id","name"}]` 且按 id 升序后进 hash。

---

## 4. 聚合与实体

### 4.1 账号与准入（`domain.account`）

**`SysUser`（聚合根）**
- 状态机：`pending`（待首次登录激活）→ `active`；`active ↔ disabled`（管理员；禁用时 `token_version+1`）；逻辑删除保留行。
- 行为：`rename(username)`（自助仅 1 次：`username_change_count` 0→1；保留字 `admin`/`support`/`official` 等拒绝）；`changeNickname`；`disable()` / `enable()`（`disabled_at`、`token_version+1`）；`touchLogin()`；`activate()`。
- 不变式：`username` 在有效行唯一（`(username, deleted_seq)`）；`ROLE_NORMAL` 在账号激活时授予；**至少一个 `active` 且持 `ROLE_ADMIN` 的账号**（由 `AdminPolicy` 跨聚合守，见 §4.1.1）。

**`UserIdentity`（实体，账号下）**
- `provider` ∈ `miniapp | wechat_union | phone | email | password`；`identifier` 规则见 schema §4.13；一个用户各 provider 的关系由索引兜底（有效 `phone` 最多 1 条可登录、`password` 因 `identifier=user_id` 最多 1 条）。
- `PasswordCredential`：`identifier = userId`，`credential = pbkdf2$210000$<salt>$<hash>`（`PasswordHasher` 端口，JDK PBKDF2WithHmacSHA256）；改密 / 补密走 upsert（`ON CONFLICT(provider, identifier, deleted_seq)`）。
- `allow_login=false` 的行登录时返回 `3004`；`sys_user.status=disabled` 的凭据登录返回 `3005`（**密码登录例外**：所有失败统一 `2004`，状态在密码校验后才判）。

**`RegistrationInvite`**
- `channel ∈ {code, phone}`；`code` 8 位去混淆字符集；`phone` 绑定 `target_value`；`max_uses` / `used_count`（CAS 兑换）；`status ∈ {pending, revoked}`，过期由 `expire_at` 现算；撤销后不可再用。
- 兑换成功：建 `SysUser(status='active', register_source='invite')` + 对应 `UserIdentity` + `sys_user_role(ROLE_NORMAL)` + `registration_invite_use`；**绝不授予 `ROLE_ADMIN`**。

**`LoginSession` / `SmsCode` / `Captcha`**
- 静默登录未命中 → `login_session(ticket, appid, openid, unionid, stage='created', expire 10min)`；手机号流程带 `ticket`；`SmsCode` 存哈希、5 分钟有效、错 5 次作废；四道频控读 `system_config`（同号 60s / 同号日 5 / 同 IP 时 10 / 全站日 500 告警）。
- 登录判定顺序沿用 daily（见需求 §3.2 与 `docs/api/auth.md`）。

#### 4.1.1 管理员自举与下限（`AdminPolicy`）
- 自举（启动 Runner，三种情况按序）：有管理员无密码 → 补随机密码；已有管理员 → 不动；无管理员 → 建 `admin`（占则 `admin2`…`admin99`，`active`，`register_source='admin'`）+ 密码凭证 + `ROLE_ADMIN` + `sys_admin_log`；密码 16 位（字符集去 `0O1ILl`）只打印一次。
- 下限（事务内实时 COUNT，不缓存）：不能停用自己 / 取消自己的 `ROLE_ADMIN`（先判，`3010`/`3011`）；最后一个 active 管理员不可停用、不可取消 `ROLE_ADMIN`（`3012`）；角色全量替换且不可清空（`1001`）；禁用 / 解禁 CAS 更新 `status`，禁用同时 `token_version+1`。

### 4.2 账本与权限（`domain.ledger`）

**`Ledger`（聚合根）**
- 字段：`name`、`currency`（V1 创建后不可改）、`status ∈ {active, archived}`、`chain_head_seq`、`chain_head_hash`、`owner_member_id`、时间列。
- 行为：`rename(name)`；`archive(actor)`（终态，写 `ledger_event`）；`appendChain(seq, hash)`（只由 `RecordAppender` 调用）。
- 不变式：`chain_head_seq` 单调，`chain_head_hash` = 最后一条 `record.hash`，创世 `SHA256(utf8(ledger.id))`；归档后**一切写操作拒绝（`3008`）**，读正常；`owner_member_id` 建账事务回填，唯一（部分唯一索引）。
- 建账事务：插 `ledger(owner_member_id=NULL)` → 插 owner `ledger_member(role_code='maintainer')` → 回填 `owner_member_id` → 从模板整份拷贝 `ledger_role` + `ledger_role_permission` → 可选套用 `category_template` → 写 `ledger_event(member.join)`。

**`LedgerMember`**
- `role_code` 只是权限档位（owner 行默认 `maintainer`）；`isOwner` = `ledger.owner_member_id == id`，**不落库、不占角色**。
- `remove()`：owner 不可被移除（`3013`）；`status='removed'`、`deleted_seq>0`、写 `ledger_event(member.remove)`；历史流水快照不变。
- `changeRole(roleCode)`：owner 行的档位不可改（`3013`）；目标角色须在 `ledger_role` 存在（`1015`）；写 `ledger_event(member.role.write)`。
- `leave()`（主动退出）：任意 active 成员；归档账本也可退出；owner 不可退出（`3015`，须先转让）；CAS `active→removed`，`removed_by_user_id=自己`，写 `ledger_event(member.leave)`。
- `transferOwner(target)`：仅 owner；目标须为本账本 active 维护者（`1015` 拒绝转给自己或审计者）；CAS 改 `ledger.owner_member_id`，不改 `role_code`；写 `ledger_event(member.transfer_owner)`；创建者始终唯一。
- `remark`（成员备注）：仅 owner 可写；trim 后空 = 清除（`NULL`）；≤20 字（`1004`）；不可写给创建者（`1015`）；**不写 `ledger_event`**（私称不进全员可见事件）；`MemberView` 的 `remark` 仅 owner 可见，`canRemove`/`canRemark` 由服务端派生。

**`LedgerRole` / `LedgerRoleTemplate`**
- 模板层（`maintainer` / `auditor`）平台管理员维护，改模板只影响之后新建的账本；实例层建账时整份拷贝，之后不回读模板。
- 角色是数据：`role_code`、`role_name` 不写死在代码里（仅种子与权限判定常量引用）。
- 可开关 8 项（`SWITCHABLE_LEDGER_PERMS`）：`record.write`、`plan.write`、`budget.write`、`asset.write`、`liability.write`、`tag.write`、`category.write`、`account.write`；5 个仅 owner 项（`member.invite`、`member.remove`、`member.role.write`、`role.permission.write`、`ledger.settings.write`）**不进行列**；`auditor` 的 `allow` 恒 0。
- 修改单格：`allow ∈ {0,1}`，仅 owner，只能改 8 项白名单、不能给 `auditor` 置 1（`1016`），写 `ledger_event(role.permission.write)`；**不允许删除行**。

**`AccessPolicy`（领域服务，两维度互不继承）**
```
requireSystem(userId, permCode):
  user = active?; is_super(ROLE_ADMIN) → 通过
  sys_user_role → sys_role_permission → sys_permission(scope='system', permCode) 命中 → 通过
  否则 403/3001
requireLedger(ledgerId, userId, permCode):
  ledger 存在且 member(ledgerId,userId,status='active',deleted_seq=0) 否则 404/4001
  member.id == ledger.owner_member_id → 通过（创建者短路）
  ledger_role_permission(ledgerId, member.role_code, permCode).allow=1 → 通过
  否则 403/3007（若该权限点是 owner-only）/ 403/3006
  写操作时 ledger.status='archived' → 403/3008（先于权限判定）
```
- 读视图 / 审计 / 链校验：所有 active 成员通过（无权限点）。
- 平台管理员（`ROLE_ADMIN`）**不因 `is_super` 获得任何账本权限**，也不是任何账本的默认成员。

**`LedgerInvite`**
- `invitee_type ∈ {phone, username}`，归一化值；`preset_role_code` 必须是本账本角色（不可为 owner）；`status ∈ {pending, accepted, expired, revoked}`；待处理唯一（`ux_ledger_invite_pending`）。
- 接受：`pending → accepted`（CAS），插 `ledger_member(role_code=preset_role_code)`，回填 `accepted_member_id`，`remark` 由邀请预填落到成员备注；写 `ledger_event(member.join)`；已加入 → `5009`；过期 / 撤销 → `5003`。

### 4.3 主数据（`domain.master`）

**`Account`**
- `type ∈ {bank, credit_card, cash, third_party, other}`；`status ∈ {active, disabled, deleted}`（`deleted` 终态）；`credit_limit` 仅信用卡类使用；余额**不存列**，按链投影（schema §5.2）。
- 期初：每账户最多一笔有效 `opening(account)`（应用事务校验，`5007` / `1008`）；创建账户可带 `openingAmount`（非 0 才生成，正→`to_account`、负→`from_account`，日期=账本启用日或指定日）。
- 删除：当前投影余额必须为 0（否则 `5006`），且无未结清？——仅余额 0 即可；`status='deleted'` 且 `deleted_seq>0`，同事务写 `ledger_event(account.status)`。
- 禁用 / 恢复：`active ↔ disabled`，写 `ledger_event(account.status)`；禁用账户不可用于新流水（`1006`）。

**`Asset`**
- `asset_type ∈ {wealth, stock, bond, property, other}`；`status ∈ {holding, matured, sold, disposed}`；`cost_amount` = 买入成本（>0）；`total_units` = 总笔数/份数（>0）；`remaining_units = total_units − Σ有效 transfer(asset_account).units`（schema §5.3）；`remaining_cost = cost_amount − Σ有效 transfer(asset_account).amount`。
- **只卖不买**：创建资产 = 买入一次，同事务写 `transfer(account_asset)` 流水（`amount=cost_amount`、`units=total_units`、`asset_id`、`from_account_id=付款账户`、`business_date=买入日`）；之后不允许追加买入（`1011`）。
- 提取（卖出）：`AssetExtractionService`，同事务写两笔（同 `asset_id`、同 `business_date`、同 `operation_id`、各自 `logical_record_id`）：
  1. `transfer(asset_account)`：`amount = cost`，`units = 本次笔数`，`to_account_id = 收款账户`（默认资产关联账户，可改，必填）；
  2. 差额 `diff = receivedAmount − cost`：`>0` → `income(amount=diff)`；`<0` → `expense(amount=|diff|, special_flag='investment_loss')`；`=0` 不生成。
  - **成本舍入**：`cost = (units == remaining_units) ? remaining_cost : round_half_up(cost_amount * units / total_units)`，且 `cost ≤ remaining_cost`。
  - 校验：`units > 0` 且 `≤ remaining_units`（`1011`）；`receivedAmount ≥ 0`；提取后 `remaining_units == 0` → 资产 `status='sold'`（若仍 holding）。
- `exclude_from_net_worth`：只影响首页总资产汇总数，不影响统计页财产视图、审计、快照、链；变更写 `ledger_event(asset.update)`。

**`Liability`**
- `liability_type ∈ {mortgage, car_loan, credit_loan, other}`；`status ∈ {active, settled}`；`initial_principal` 为**登记本金**；
- 创建两种 `mode`（同一 `POST /liabilities`）：
  - `opening`（存量贷款）：同事务写 `opening(opening_kind='liability', liability_id, amount=principal)`；
  - `borrow`（新借入）：同事务写 `transfer(external_in, to_account_id=放款账户, liability_id, amount=principal)`。
  两者 `amount == initial_principal`；审计校验 `initial_principal = Σ opening(liability) + Σ external_in`。
- `remaining_principal` 按 schema §5.4 投影；每期还款 = 一条 `expense`（可带 `liability_id`、`principal_amount`、`interest_amount`；`LiabilityPolicy` 校验 `principal ≤ remaining`，否则 `1009`）；剩余本金归 0 → `status='settled'` 并写 `ledger_event(liability.settle)`。
- 还本付息归一化：两者皆空 → 视为不记负债（`principal=null, interest=null`，全额支出）；只填一项 → 按 `amount − 该项` 补齐另一项（负值拒绝 `1009`）；两项都填 → 必须 `amount = principal + interest`。

**`Category` / `CategoryTemplate` / `Tag`**
- `Category`：`direction ∈ {income, expense}` 两棵树；最多 3 级；`parent_id` 必须同账本同方向；同父下有效重名拒绝（`1012`）；改名不改 id、写 `ledger_event(category.rename)`；停用 `status='disabled'` 不可用于新流水，历史不受影响；不物理删除。
- 套用模板：复制 `category_template` 整棵树为新 id 的 `category`，已存在同名路径跳过；可多次调用；之后与模板无关。
- `Tag`：扁平，有效重名拒绝；逻辑删除（`deleted_seq`），不写事件或写 `tag.*`（写 `ledger_event` 记 `tag.rename`/`tag.delete`）；历史流水保留标签快照。

### 4.4 流水 `Record` 与 hash 链（`domain.record`，核心）

**值对象**：`BusinessType`（income/expense/refund/transfer/opening/adjustment）、`RecordRole`（normal/reversal/correction）、`TransferKind`、`OpeningKind`、`SpecialFlag`（investment_loss）、`RecordId`、`LogicalRecordId`、`OperationId`。

**`Record`（物理记录，append-only，字段 = schema §3.1）**
- 分组：链身份（`id/ledger_id/seq/prev_hash/hash`）→ 业务身份（`business_type/record_role/logical_record_id/operation_id/reversal_of/refund_of`）→ 人员快照（actor/owner）→ 类别/标签快照 → 双账户快照 → 资产/负债快照 → 关联与类型（`transfer_kind/opening_kind/plan_*/special_flag`）→ 金额（`amount/principal_amount/interest_amount/units`）→ 日期（`business_date/created_at`）→ 备注/预留。
- **不可变**：无 update/delete；一切修改 = 追加新记录；数据库触发器兜底。
- **当前有效态（`EffectiveRecordResolver`）**：同一 `logical_record_id` 下，取「未被任何有效 `reversal` 指向」的那条 `normal`/`correction`；若没有 → 该逻辑单已删除（`effective = null`）。`reversal_of` 指向**被冲销的物理记录**；`refund_of` 指向原支出的**逻辑单据号**。
- 逐次还原：同一 `logical_record_id` 内按 `operation_id` 分组，每组 = 本次的 `reversal` + `correction`。

**`RecordValidator`（按业务类型归一化与校验）**

| business_type | 必填 / 方向规则 | 禁止 / 特例 |
|---|---|---|
| `income` | `amount>0`、`businessDate`、`categoryId`（末级收入类别）、`toAccountId?`、`ownerUserId?`、`tagIds≤10` | `fromAccountId` 必须空；`liabilityId` 必须空 |
| `expense` | `amount>0`、`businessDate`、`categoryId`（支出类别）、`fromAccountId?` | `principal/interest` 仅在有 `liabilityId` 时允许；`principal+interest=amount`、本金≤剩余本金；`toAccountId` 必须空 |
| `refund` | `refundOf`（原支出逻辑单）、`amount>0`、`businessDate`、`toAccountId?`（默认原支出 `fromAccountId`） | 类别强制继承原单；归属人 / 标签 / 资产 / 负债默认继承原单可改；累计有效退款 ≤ 原单当前净额；`fromAccountId` 空 |
| `transfer(account_account)` | `fromAccountId`、`toAccountId` 均必填且不同，`amount>0`，`categoryId` 空 | — |
| `transfer(account_asset)` | 买入：`fromAccountId` 必填、`toAccountId` 空、`assetId`、`units=total_units`、`amount=cost_amount` | 每个资产仅一次买入（随资产创建） |
| `transfer(asset_account)` | 提取：`toAccountId` 必填、`fromAccountId` 空、`assetId`、`units>0`、`amount=本次成本` | 仅由提取服务生成 |
| `transfer(external_in)` | `toAccountId` 必填、`fromAccountId` 空、`amount>0`、可选 `liabilityId` | `categoryId` 空 |
| `opening(account)` | 账户期初：`amount>0`（恒正）、`fromAccountId`（余额为负时）与 `toAccountId`（余额为正时）**恰有其一**、`businessDate` | 每账户最多一笔有效 opening |
| `opening(liability)` | `liabilityId` 必填、`amount>0`、账户列皆空、`categoryId` 空 | 仅随负债登记（`mode=opening`）生成 |
| `adjustment` | `amount>0`、`remark` 必填（原因）、`fromAccountId`（调减）与 `toAccountId`（调增）恰有其一 | `categoryId` 空 |

所有类型：`businessDate` ∈ `[账本创建日, 今天]`；快照字段按 `Limits` 校验（`1004`）；关联 id 必须属于本账本且有效（`1006`）；`business_type ∈ {transfer, opening}` 的类别必须空；`adjustment/opening` 不进收支。

> 类别必填的例外（系统内部生成，不经 `POST /records` 的普通记账校验）：① 退款继承原单类别；② 资产提取的差额 `income` / `expense` 类别可空（`diffCategoryId` 可选传入，未传则统计归「未分类」）。

**`ChainHasher` / `RecordAppender`**
- `hash = lowerHex(SHA256( ascii(seq) + contentJson + prevHash ))`；`contentJson` 为 §3.1 全部列（除 `seq/prev_hash/hash`）按**固定字段顺序**序列化，紧凑无空格，`NULL→null`，字符串标准转义，`tag_snapshots_json` 先按 id 升序规范化。
- 追加在**用例事务内串行**：读 `ledger.chain_head_*` → `seq=head.seq+1`、`prev_hash=head.hash` → 计算 hash → 插 `record` → 更新 `ledger.chain_head_seq/hash/updated_at`。一次操作产生多条（冲红+更正、提取两笔）时按顺序逐条追加，共用一个 `operation_id`，每条各自 `logical_record_id`。

**`RecordModifier`（修改 / 删除）**
- `modify(logicalId, desired)`：取当前有效记录（无 → 4002）；`desired.businessType` 与当前不同 → `1019`（类型记错只能删后重记）；生成两条同事务、同新 `operation_id`：
  - `reversal`：继承原单全部业务字段，`amount/units/principal_amount/interest_amount` 取反，`business_date` **继承原单**，`reversal_of = 原物理 id`，`logical_record_id` 不变；
  - `correction`：新值，正金额，业务字段与 `business_type` 继承原单（`logical_record_id` 不变）；`business_date`：请求未传或与原单相同 → **继承原单**；传了不同的值 → 用新值并在响应标 `periodShifted=true`（跨期改期）。
  - 原单有有效退款时，新 `amount` 不得低于累计有效退款（`1010`）。
- `delete(logicalId)`：仅插一条 `reversal`（同规则）；原支出有有效退款时禁止删除（`1010`）；无当前有效记录 → `4002`。

**`RefundPolicy`**
- 创建退款：解析原支出逻辑单（须为 `expense` 且存在有效记录，否则 `1010`）；类别 = 原单当前类别（请求传别的类别 → `1010` 或忽略，文档定拒绝 `1010`）；`ownerUserId/assetId/liabilityId/tagIds` 缺省继承原单（可改）；`fromAccountId` 必须空、`toAccountId` 缺省原单 `fromAccountId`；`business_date` 用退款自身日期；`refund_of = 原 logicalRecordId`；
- 限额：`Σ有效 refund.amount(该原单) + 新 amount ≤ 原单当前有效净额`；超出 `1010`。

**`AssetExtractionService`**：见 §4.3 `Asset`（两笔记录；差额标记 `investment_loss`；`units/成本` 规则）。

### 4.5 长期计划与预算（`domain.plan`）

**`Plan`（系列头，聚合根）**：`direction ∈ {income, expense}`、`period ∈ {month, quarter, year}`、`total_periods?`（null=无限期）、`period_no?`（**当前期号=当前待办期号**，有期号系列非空、无期号系列为空）、`occurrence_no`（内部游标，从 1 递增）、`status ∈ {active, paused, ended}`、`paused_at?`、`remind_enabled`。
- `plan.period_no` 只存当前期；下一期不落库，由确认 / 跳过 / 恢复事务用 `+1`（+k）算出来。
- 游标校正（`PATCH plan`）：改 `periodNo` / `occurrenceNo` 同步改当前未确认待办的 `period_no` / `occurrence_no`（不改金额等内容）；`period_no` 类型（有 / 无期号）不可切换（`1013`）；`periodNo > totalPeriods` 拒绝（`1013`）。
- `pause()`：`active → paused`（`paused_at=now`），当前待办 `pending → frozen`；不动游标、不写 `ledger_event`。
- `resume()`：`paused → active`（`paused_at=null`）；设冻结待办原到期日 `d0`，求最小 `k ≥ 0` 使 `advance(d0, period, k) ≥ today`：
  - `occurrence_no += k`；有期号时 `period_no += k`；`pending.business_date = advance(d0, period, k)`；`pending.status = pending`；`plan.occurrence_no/period_no` 同步为同一值；
  - 不补生成中间 k 条待办；若新 `period_no > total_periods` → `plan.status='ended'`、冻结待办 `skipped`。
- `end()`：`active/paused → ended`；当前待办（pending/frozen）→ `skipped`；不可逆。

**`PlanPreset`（按期预设）**：目标键二选一（有期号 `period_no` / 无期号 `occurrence_no`），与 `pending` 键同值域；覆盖字段可空（`null` = 继承上一笔）；`cleared_fields`（JSON 数组）显式清空字段名（`tags`、`account_id`、`owner_user_id`、`remark`、`liability_id`、`principal_amount`、`interest_amount`、`category_id`；**不允许清空 `amount`、`direction`、`category` 在确认时必填校验**）。唯一键 `(plan_id, period_no)` / `(plan_id, occurrence_no)`（有效行）。

**`Pending`（链外待办，每系列任一时刻最多一条活跃）**：`status ∈ {pending, frozen, confirmed, skipped}`；`(plan_id, occurrence_no)` 全局唯一（含历史）；部分唯一索引保证 `deleted_seq=0 AND status IN (pending, frozen)` 每系列至多 1 条。

**`PlanRollingService` 算法**
- **建系列**：`POST /plans` 必填 `first`（首笔待办的业务日期、金额、类别等）→ 插 `plan`（`occurrence_no=1`，`period_no=入参`）→ 生成首条 `pending`（`occurrence_no=1`、`period_no=plan.period_no`、`direction=plan.direction`）。
- **生成下一笔（`generateNext(plan, sourceRecord | sourcePending)`）**：
  1. `nextOcc = cur.occurrence_no + 1`；`nextPeriod = plan.period_no != null ? cur.period_no + 1 : null`；`nextDate = advance(cur.business_date, plan.period, 1)`；
  2. 若 `plan.total_periods != null && nextPeriod != null && nextPeriod > total_periods` → `plan.status='ended'`，不生成；
  3. 查预设：`plan_preset(plan_id, period_no=nextPeriod)` 或 `(plan_id, occurrence_no=nextOcc)`（有效行）；
  4. 逐字段取值：`cleared_fields` 含该字段 → 清空；预设该字段非 null → 预设值；否则 → **继承来源**同字段（金额必继承/覆盖，非 0）；
  5. 继承来源：`confirm` 用刚生成的 record；`skip` 用本系列最近一笔已确认有效 record，若不存在（首期待办被跳过）则用被跳过的待办本身；
  6. 写新 `pending`（`status='pending'`），更新 `plan.occurrence_no=nextOcc`、`plan.period_no=nextPeriod`。
- **确认（`confirm(pendingId, 可选覆盖字段)`）**：`pending` 必须 `pending`（`frozen`/`confirmed`/`skipped` → `5004`）；校验类别必填（`1020`）等 → 生成 `income`/`expense` 记录（`plan_id`、`plan_direction=direction`、`occurrence_no`、`period_no` 快照；`account_id` 按 direction 映射 `to/from_account_id`；`business_date=pending.business_date`）→ `pending.status='confirmed'` 写 `record_id/logical_record_id` → `generateNext(plan, record)` → 同事务返回 `{ record, nextPending }`。
- **跳过（`skip(pendingId)`）**：必须 `pending`；`status='skipped'` → `generateNext(plan, 上一笔 record 或本 pending)` → 立即生成下一条（避免停摆）。
- 已入账流水是快照：改计划头 / 预设不追溯；改待办只影响该条（`PATCH pending` 仅 `pending`/`frozen` 态可改内容，`frozen` 仅允许改非日期字段？——V1 简化为 `pending` 态可改，`frozen` 拒绝 `5004`）。
- 计划层任何变更（`plan` / `plan_preset` / `pending` / `budget`）**不写 `ledger_event`、不进链、审计页不可见**。

**`Budget`**：`period_type ∈ {month, year}`、`period_key`（`YYYY-MM` / `YYYY`）、`direction`、`category_id?`（null=该方向总预算）、`amount ≥ 0`；唯一键 `(ledger_id, period_type, period_key, direction, IFNULL(category_id,''))`（有效）；`amount=0` 表示清除该行（软删）。父子独立、不自动汇总；预算实际 = 按 `business_date` 归期、按 `amount` 全额（不切会计口径）、支出 = expense − refund。

### 4.6 审计与投影（`domain.audit` / `domain.projection`）

- **`LedgerEvent`**：append-only；动作 = 配置层：`member.invite`、`member.join`、`member.remove`、`member.leave`、`member.transfer_owner`、`member.role.write`、`role.permission.write`、`category.create/rename/disable`、`tag.*`、`account.status`、`account.credit_limit`、`asset.update`、`liability.settle`、`ledger.settings.write`、`user.rename` 等；**排除**计划层 / 预算。
- **`SysAdminLog`**：平台侧（用户状态 / 系统角色 / 配置 / 注册邀请 / 账本角色模板 / 自举）；append-only。
- **`ChainVerifier`**：从 `fromSeq`（默认 1）到 `chain_head_seq` 重算 hash 并比对 `prev_hash` 衔接与链尾等于 `ledger.chain_head_*`；返回 `ok / firstBrokenSeq`。
- **`Checkpoint`**：性能加速；`seq + chain_hash + 余额/聚合快照`；非安全锚点，可重建；V1 可只按时间手动 / 定时固化。
- **投影（全部从链上求和，不存事实列）**：见 schema §5.1–§5.6：有效态、账户余额、资产剩余 units、负债剩余本金、收支净额（`expense − refund`，任意分组）、预算实际、投资亏损、本息三口径（现金流 `amount` / 损益 `COALESCE(interest_amount,0)`（无 `liability_id` 的支出按全额）/ 净资产扣本金）、首页汇总。

---

## 5. 端口与用例（映射 API）

> **现状说明**：下表是长期目标端口划分；当前实际端口见 §2。`LookupSupport`、`TemplateSupport` 的取数/落库已迁到 `infrastructure.persistence` 的 `JdbcLookupRepository`、`JdbcCategoryTemplateRepository`；其余用例的 SQL 仍在 `application/usecase` 内以字符串经 `SqlGateway` 执行（过渡实现，逐服务收敛到仓储端口）。`common:domain` 已承担 hash 链（`RecordChain` / `Sha256`）、计划周期（`PlanCycle`）、预算期间（`BudgetPeriod`）、主数据校验（`MasterRules` / `Limits` / `AssetRules` / `LoanRules`）等规则。

| 用例 | 领域 / 服务 | 仓储 / 端口 | 接口文件 |
|---|---|---|---|
| 图形验证 / 发短信 / 校验 / 登录 | `AuthUsecase` + `SysUser` + `LoginSession` | `SysUserRepository`、`LoginSessionRepository`、`SmsCodeRepository`、`WechatClient`、`SmsSender`、`RateLimiter`、`TokenSigner` | `api/auth.md` |
| 邀请码兑换 / 注册 | `AuthUsecase.redeemInvite` | `RegistrationInviteRepository`（CAS）、`SysUserRepository` | `api/auth.md` |
| 改资料 / 改密码 / 偏好 | `MeUsecase` | `SysUserRepository`、`UserPrefRepository` | `api/auth.md` |
| 管理员：用户 / 角色 / 配置 / 邀请 / 模板 / 日志 | `AdminUsecase` + `AdminPolicy` | `SysUserRepository`、`SystemConfigRepository`、`RegistrationInviteRepository`、`AdminLogRepository`、`LedgerRoleTemplateRepository` | `api/admin.md` |
| 账本 CRUD / 归档 / 成员 / 邀请 / 角色矩阵 | `LedgerUsecase` + `AccessPolicy` | `LedgerRepository`、`LedgerMemberRepository`、`LedgerInviteRepository`、`LedgerRoleRepository` | `api/ledger.md` |
| 类别 / 标签 / 账户 / 资产 / 负债维护 | `MasterDataUsecase` | `CategoryRepository`、`TagRepository`、`AccountRepository`、`AssetRepository`、`LiabilityRepository` | `api/master.md` |
| 记一笔 / 退款 / 修改 / 删除 | `RecordUsecase` + `RecordValidator` + `RecordModifier` + `RefundPolicy` + `RecordAppender` | `RecordRepository`、`LedgerRepository`（链头）、各主数据仓储 | `api/records.md` |
| 资产买入 / 提取 | `AssetExtractionService` | 同上 + `RecordAppender` | `api/master.md`、`api/records.md` |
| 负债登记 / 还款 / 结清 | `LiabilityPolicy` | 同上 + `RecordAppender` | `api/master.md`、`api/records.md` |
| 计划 / 预设 / 待办确认·跳过 / 暂停恢复 | `PlanUsecase` + `PlanRollingService` | `PlanRepository`、`PlanPresetRepository`、`PendingRepository`、`RecordRepository`、`RecordAppender` | `api/plan-budget.md` |
| 预算读写 | `BudgetUsecase` | `BudgetRepository` | `api/plan-budget.md` |
| 首页 / 统计 / 预算对比 / 财产 | `StatsUsecase` + `StatsCalculator`、`HomeSummary` | `RecordRepository`（只读查询）、各主数据仓储 | `api/stats.md` |
| 事件时间线 / 链校验 | `AuditUsecase` + `ChainVerifier` | `LedgerEventRepository`、`RecordRepository`、`LedgerRepository` | `api/stats.md` |

**外部端口**：`WechatClient`（`jscode2session`）、`SmsSender`（腾讯云短信）、`TokenSigner`（HMAC-SHA256 无状态 token）、`PasswordHasher`（PBKDF2）、`RateLimiter`（进程内，单实例）、`CaptchaStore`（进程内 TTL）。

---

## 6. 事务边界（与 schema §6 一致）

| 场景 | 同事务内容 | 事务外 |
|---|---|---|
| 记一笔 | 校验 → 取链头 → 插 `record` → 更新 `ledger.chain_head_*` | — |
| 修改 | 插 `reversal` + `correction`（同 `operation_id`）→ 两次追加链 → 更新链头 | — |
| 删除 | 插 `reversal` → 追加链 → 更新链头 | — |
| 退款 | 校验限额 / 继承 → 插 `refund` → 追加链 | — |
| 资产买入 | 插 `asset` + `transfer(account_asset)` → 追加链 | — |
| 资产提取 | 插 `transfer(asset_account)` + 差额 `income/expense` → 追加链 → 资产状态（若清零）→ 写 `ledger_event(asset.update)` | — |
| 负债登记 | 插 `liability` + `opening(liability)` / `transfer(external_in)` → 追加链 → 写 `ledger_event` | — |
| 负债还款 | 插 `expense`（本息）→ 追加链 → 若剩余归 0 更新 `liability.status='settled'` + 事件 | — |
| 账户创建 / 期初 | 插 `account` +（可选）`opening(account)` → 追加链 | — |
| 删除账户 | 校验投影余额=0 → 更新 `status='deleted', deleted_seq` + 事件 | — |
| 待办确认 | 更新 `pending` + 插 `record` + `generateNext`（插新 `pending` / 可能结束 `plan`）→ 追加链 → 更新 `plan` 游标 | — |
| 跳过 / 删除待办 | 更新 `pending.status` → `generateNext` → 更新 `plan` 游标 | — |
| 暂停 / 恢复 | 更新 `plan.status/paused_at` + 待办 `frozen`/恢复顺延 | — |
| 建账 | 插 `ledger` → owner `ledger_member` → 回填 `owner_member_id` → 拷贝角色模板 → 可选类别模板 → 写事件 | — |
| 配置变更 | 主数据更新 + 写 `ledger_event`（before/after） | — |
| 登录 / 短信 | 只读写必要的会话 / 验证码行 | 微信 / 短信 IO 在事务外；验证码哈希在写前算 |

SQLite 单写者：写用例 `BEGIN IMMEDIATE`（Spring `@Transactional` + 连接池 1），事务内不做任何外部 IO。

---

## 7. 本轮新定 / 需知情的设计点

1. **资产成本舍入**：`round_half_up(cost_amount * units / total_units)`，最后一次清仓取 `remaining_cost` 兜尾差（不会出现 1 分钱对不上）。
2. **待办继承来源**：`confirm` 继承刚入账的流水；`skip` 继承本系列最近一笔已确认流水，首期被跳则沿用被跳过的待办本身（否则首期跳过后无字段可继承）。
3. **恢复顺延**：`k` = 使 `advance(frozenDate, period, k) ≥ today` 的最小整数，`occurrence_no`（及有期号时的 `period_no`）同加 `k`；不补中间待办；超过 `total_periods` 则自动结束。
4. **负债 `initial_principal` 口径**（已同步 schema §4.7/§5.4）：存量贷款 = `opening(liability)` 金额；新借入 = `transfer(external_in)` 金额；审计校验两者之和。
5. **会计口径（D49）**：`accountingExpense = Σ(有 liability_id 的 expense → COALESCE(interest_amount,0)；其余 expense → amount) − Σ refund.amount`；现金流口径 = `Σ expense.amount − Σ refund.amount`。预算实际始终按现金流全额。
6. **首页财产 vs 统计财产**：首页总资产汇总数应用 `exclude_from_net_worth`（该资产不计入）；统计页财产视图按完整口径不排除。
7. **业务日期下界**：`账本创建日`（按 Asia/Shanghai 折算的 `ledger.created_at` 日期）。
8. **未做（V1 明确）**：服务端幂等键（防重复提交靠前端置灰，P1 补 `X-Request-Id`）、账户余额维护、附件、split_group、市值跟踪、负债权转让；成员侧「退出账本 / 转让创建者 / 成员备注」已在 V2.2 补齐，账本删除与取消归档仍不做（审计链 append-only）。
