# 家庭记账 · 表设计（V1 / SQLite）

> 依据：`../../ai_agents/docs/00-需求梳理-家庭记账V1.md`（V2.1 校订版）  
> 状态：表设计已落为迁移；本文定义结构与约束，迁移脚本与本文一一对应。  
> 迁移脚本落点：`server/infrastructure/src/main/resources/db/migration/`（Flyway，只追加不修改）：`V1__init.sql`（全部表/约束/索引/触发器）、`V2__seed_rbac.sql`（RBAC 种子，对应 `seed.sql` 的 INSERT 部分）；`V3`–`V5` 为增量迁移（V5 给 `ledger_invite` 增加 `remark` 列）；`V6__import_bill.sql` 为账单导入三表（`import_batch` / `import_item` / `import_rule`，见 §4.15）；`V7__import_rule_scope.sql` 给 `import_rule` 增加 `scope_user_id` 列并重建唯一索引（规则区分账本共享 / 仅自己）；`V8__import_skip_rule.sql` 重建 `import_rule` 放行 `rule_type='skip'`（支付方式→默认跳过，`target_id` 为空）。

## 1. 通用约定

| 项    | 约定                                                                               |
| ---- | -------------------------------------------------------------------------------- |
| 数据库  | SQLite（WAL、`busy_timeout=5000`、单实例；写事务短、串行）                                      |
| 命名   | 表名 / 列名 `snake_case`；主键统一 `id`；账本域表都带 `ledger_id`                                |
| 主键   | `TEXT`，应用层生成 ULID（26 位、按时间有序）；不用自增整数做业务主键                                        |
| 金额   | `INTEGER`，单位**分**；不用浮点/REAL。`amount=0` 无意义，拒绝写入                                  |
| 数量   | `units` / `total_units` 为正整数；冲红时取反                                               |
| 业务日期 | `business_date` 用 `TEXT 'YYYY-MM-DD'`（用户选择的日历日，不做时区换算）                           |
| 时间戳  | `created_at` / `updated_at` / `*_at` 用 `INTEGER`，UTC 毫秒                          |
| 布尔   | `INTEGER 0/1`；列名以 `is_` / `has_` 开头                                              |
| 枚举   | `TEXT` + `CHECK`；取值见各表                                                           |
| 逻辑删除 | 可变主数据/计划表带 `deleted_seq INTEGER NOT NULL DEFAULT 0`，`0`=有效；删除写删除时刻毫秒（>0）。链上事实表不带 |
| 外键   | **只做逻辑外键**（应用层校验），不建物理 `FOREIGN KEY`，便于 append-only 归档与顺序重放                      |
| 快照   | 流水里的名称/路径/标签快照用独立列存下当时值；`record` 不另存整份 content JSON，避免双份源                        |
| 账本隔离 | 所有账本域查询必须带 `ledger_id`；`record.seq` 按 `ledger_id` 独立递增                           |

**哈希链固定口径**：`SHA-256`，小写十六进制；`seq` 为十进制 ASCII；`prev_hash` 为 64 位小写十六进制；`content_json` 为 UTF-8、紧凑无空格 JSON。  
`hash = hex(SHA256(ascii(seq) + content_json + prev_hash))`。  
创世：账本创建时 `chain_head_seq=0`、`chain_head_hash=hex(SHA256(utf8(ledger_id)))`；首笔 `seq=1` 的 `prev_hash` 即该值。

---

## 2. 表清单

| 分组 | 表 | 说明 |
|---|---|---|
| 平台账号与系统 RBAC | `sys_user` / `sys_user_identity` / `sys_role` / `sys_permission` / `sys_user_role` / `sys_role_permission` / `sys_user_capability` / `system_config` / `sys_admin_log` / `user_pref` / `registration_invite` / `registration_invite_use` / `login_session` / `sms_code` / `sms_send_log` | 对齐 daily §2–§3；`scope='system'` 权限走系统 RBAC，`is_super` 超管短路 |
| 账本与账本维度权限 | `ledger` / `ledger_member` / `ledger_invite` / `ledger_role_template` / `ledger_role_template_permission` / `ledger_role` / `ledger_role_permission` | 对齐 daily 家庭权限结构：模板层 + 每账本快照；创建者=`ledger.owner_member_id` 不占角色 |
| 主数据 | `account` / `asset` / `liability` / `category` / `category_template` / `tag` | 账户、资产、负债、类别、模板、标签 |
| 事实与审计  | `record` / `ledger_event` / `checkpoint`                                                           | 流水主链、配置事件、固化点                        |
| 计划与预算  | `plan` / `plan_preset` / `pending` / `budget`                                                      | 长期计划系列头、按期预设、链外待办、预算                 |
| 账单导入        | `import_batch` / `import_item` / `import_rule`                                                    | 微信 / 支付宝账单导入批次、行去向与去重、映射记忆规则（V6 / V7 作用域） |
| 可选投影缓存 | `account_balance_cache`                                                                            | 可重建缓存，V1 可不建                         |

> 明确**不建**：`record_tag` 关联表（`record.tag_snapshots_json` 存快照，筛选时用 SQLite `json_each`；量大再物化读模型）；  
> 物理外键表（只逻辑外键）；`split_group` / `attachment_hash` 的关联表（V1 只留字段）。`plan_preset`/`pending`/`budget` 的变更**不写 `ledger_event`**。

---

## 3. 核心表 `record`（流水 / hash 链）

### 3.1 字段

| 列                            | 类型      | 约束 / 默认                 | 说明                                                                                    |
| ---------------------------- | ------- | ----------------------- | ------------------------------------------------------------------------------------- |
| `id`                         | TEXT    | PK                      | 记录 ID（ULID）                                                                           |
| `ledger_id`                  | TEXT    | NOT NULL                | 归属账本                                                                                  |
| `seq`                        | INTEGER | NOT NULL                | 账本内从 1 递增；写入时在账本行锁内取 `chain_head_seq+1`                                               |
| `prev_hash`                  | TEXT    | NOT NULL                | 前一条 `hash`（首条为创世 hash）                                                                |
| `hash`                       | TEXT    | NOT NULL                | 本条 hash，见 §3.3                                                                        |
| `business_type`              | TEXT    | NOT NULL, CHECK 六类      | `income` / `expense` / `refund` / `transfer` / `opening` / `adjustment`               |
| `record_role`                | TEXT    | NOT NULL, CHECK         | `normal` / `reversal` / `correction`                                                  |
| `logical_record_id`          | TEXT    | NOT NULL                | 逻辑单据号：同一笔账的所有物理记录共用                                                                   |
| `operation_id`               | TEXT    | NOT NULL                | 操作批次号：一次用户操作（可为冲红+更正两条，或提取的调拨+差额两笔）共用                                                 |
| `reversal_of`                | TEXT    | NULL                    | 仅 `record_role='reversal'` 非空：指向被冲销的物理 `record.id`                                    |
| `refund_of`                  | TEXT    | NULL                    | 仅 `business_type='refund'` 非空：指向原支出的 `logical_record_id`（不是物理 id）                     |
| `actor_user_id`              | TEXT    | NOT NULL                | 记账人用户 id                                                                              |
| `actor_name_snapshot`        | TEXT    | NOT NULL                | 记账人当时名称（≤32 字符，超长拒绝）                                                                  |
| `owner_user_id`              | TEXT    | NULL                    | 归属人用户 id；`NULL` 表示公共/未指定                                                              |
| `owner_name_snapshot`        | TEXT    | NULL                    | 归属人当时名称；公共可存 `公共`（≤32）                                                                |
| `category_id`                | TEXT    | NULL                    | 末级类别 id；无类别类型（调拨/期初/调整）为空                                                             |
| `category_name_snapshot`     | TEXT    | NULL                    | 当时末级类别名（≤32）                                                                          |
| `category_path_snapshot`     | TEXT    | NULL                    | 当时完整路径快照（如 `餐饮/外卖`，D16 要求另存）                                                          |
| `tag_snapshots_json`         | TEXT    | NOT NULL DEFAULT `'[]'` | JSON 数组 `[{"id":"...","name":"..."}]`，按 id 升序；单笔≤10 个，name≤24；不是 id 数组                |
| `from_account_id`            | TEXT    | NULL                    | 资金流出账户（见 §3.4 方向约定）                                                                   |
| `from_account_name_snapshot` | TEXT    | NULL                    | 转出账户名（≤32）                                                                            |
| `from_account_tail_snapshot` | TEXT    | NULL                    | 转出账户尾号 4 位                                                                            |
| `to_account_id`              | TEXT    | NULL                    | 资金流入账户                                                                                |
| `to_account_name_snapshot`   | TEXT    | NULL                    | 转入账户名（≤32）                                                                            |
| `to_account_tail_snapshot`   | TEXT    | NULL                    | 转入账户尾号 4 位                                                                            |
| `asset_id`                   | TEXT    | NULL                    | 关联资产 id                                                                               |
| `asset_name_snapshot`        | TEXT    | NULL                    | 资产当时名称（≤40）                                                                           |
| `liability_id`               | TEXT    | NULL                    | 关联负债 id（借入 / 还款 / 期初负债）                                                               |
| `liability_name_snapshot`    | TEXT    | NULL                    | 负债当时名称                                                                                |
| `transfer_kind`              | TEXT    | NULL                    | 仅 `transfer` 非空：`account_account` / `account_asset` / `asset_account` / `external_in` |
| `opening_kind`               | TEXT    | NULL                    | 仅 `opening` 非空：`account` / `liability`                                                |
| `amount`                     | INTEGER | NOT NULL, CHECK `<>0`   | 金额（分）；正常/更正为正，冲红为目标金额取反                                                               |
| `principal_amount`           | INTEGER | NULL                    | 本金（分）；无本息含义时可空                                                                        |
| `interest_amount`            | INTEGER | NULL                    | 利息（分）；无本息含义时可空                                                                        |
| `business_date`              | TEXT    | NOT NULL                | 业务日期 `YYYY-MM-DD`；冲红继承原单；更正默认继承原单                                                     |
| `created_at`                 | INTEGER | NOT NULL                | 操作/入账时间 UTC ms；链按 `seq` 不按它排序                                                         |
| `remark_snapshot`            | TEXT    | NULL                    | 摘要/备注（≤200 字符）                                                                        |
| `units`                      | INTEGER | NULL                    | 买入时=总笔数快照；提取时为提取笔数；冲红取反                                                               |
| `plan_id`                    | TEXT    | NULL                    | 关联长期计划系列头 id                                                                          |
| `plan_direction`             | TEXT    | NULL                    | 当时计划方向快照 `income`/`expense`（D31；不随计划头改动）                                              |
| `occurrence_no`              | INTEGER | NULL                    | 当时计划的内部序号快照                                                                           |
| `period_no`                  | INTEGER | NULL                    | 当时计划的业务期号快照（可空）                                                                       |
| `special_flag`               | TEXT    | NULL                    | 特殊标记：`investment_loss`（资产提取差额<0 自动生成的 expense）；其余空                                    |
| `split_group`                | TEXT    | NULL                    | **预留**：将来一次录入多笔拆分；V1 恒空但进 hash                                                        |
| `attachment_hash`            | TEXT    | NULL                    | **预留**：将来凭证附件 hash；V1 恒空但进 hash                                                       |

### 3.2 表级 CHECK 与索引

```sql
CREATE TABLE record (
  id TEXT PRIMARY KEY,
  ledger_id TEXT NOT NULL,
  seq INTEGER NOT NULL,
  prev_hash TEXT NOT NULL,
  hash TEXT NOT NULL,
  business_type TEXT NOT NULL CHECK (business_type IN ('income','expense','refund','transfer','opening','adjustment')),
  record_role TEXT NOT NULL CHECK (record_role IN ('normal','reversal','correction')),
  logical_record_id TEXT NOT NULL,
  operation_id TEXT NOT NULL,
  reversal_of TEXT,
  refund_of TEXT,
  actor_user_id TEXT NOT NULL,
  actor_name_snapshot TEXT NOT NULL,
  owner_user_id TEXT,
  owner_name_snapshot TEXT,
  category_id TEXT,
  category_name_snapshot TEXT,
  category_path_snapshot TEXT,
  tag_snapshots_json TEXT NOT NULL DEFAULT '[]',
  from_account_id TEXT,
  from_account_name_snapshot TEXT,
  from_account_tail_snapshot TEXT,
  to_account_id TEXT,
  to_account_name_snapshot TEXT,
  to_account_tail_snapshot TEXT,
  asset_id TEXT,
  asset_name_snapshot TEXT,
  liability_id TEXT,
  liability_name_snapshot TEXT,
  transfer_kind TEXT,
  opening_kind TEXT,
  amount INTEGER NOT NULL CHECK (amount <> 0),
  principal_amount INTEGER,
  interest_amount INTEGER,
  business_date TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  remark_snapshot TEXT,
  units INTEGER,
  plan_id TEXT,
  plan_direction TEXT,
  occurrence_no INTEGER,
  period_no INTEGER,
  special_flag TEXT,
  split_group TEXT,
  attachment_hash TEXT,
  CHECK (record_role <> 'reversal' OR reversal_of IS NOT NULL),
  CHECK ((business_type = 'refund' AND refund_of IS NOT NULL) OR (business_type <> 'refund' AND refund_of IS NULL)),
  CHECK ((business_type = 'transfer' AND transfer_kind IS NOT NULL
          AND transfer_kind IN ('account_account','account_asset','asset_account','external_in'))
      OR (business_type <> 'transfer' AND transfer_kind IS NULL)),
  CHECK ((business_type = 'opening' AND opening_kind IS NOT NULL AND opening_kind IN ('account','liability'))
      OR (business_type <> 'opening' AND opening_kind IS NULL)),
  CHECK ((plan_id IS NOT NULL AND occurrence_no IS NOT NULL
          AND plan_direction IS NOT NULL AND plan_direction IN ('income','expense'))
      OR (plan_id IS NULL AND occurrence_no IS NULL AND plan_direction IS NULL AND period_no IS NULL)),
  CHECK (special_flag IS NULL OR special_flag = 'investment_loss'),
  CHECK (principal_amount IS NULL OR interest_amount IS NULL OR amount = principal_amount + interest_amount)
);

CREATE UNIQUE INDEX ux_record_seq ON record(ledger_id, seq);
CREATE UNIQUE INDEX ux_record_hash ON record(ledger_id, hash);
CREATE INDEX ix_record_type_date ON record(ledger_id, business_type, business_date, seq);
CREATE INDEX ix_record_cat_date ON record(ledger_id, category_id, business_date);
CREATE INDEX ix_record_logical ON record(ledger_id, logical_record_id, seq);
CREATE INDEX ix_record_operation ON record(ledger_id, operation_id);
CREATE INDEX ix_record_reversal ON record(ledger_id, reversal_of) WHERE reversal_of IS NOT NULL;
CREATE INDEX ix_record_refund ON record(ledger_id, refund_of) WHERE refund_of IS NOT NULL;
CREATE INDEX ix_record_asset ON record(ledger_id, asset_id, business_date) WHERE asset_id IS NOT NULL;
CREATE INDEX ix_record_plan ON record(ledger_id, plan_id, occurrence_no) WHERE plan_id IS NOT NULL;
CREATE INDEX ix_record_liability ON record(ledger_id, liability_id, business_date) WHERE liability_id IS NOT NULL;
CREATE INDEX ix_record_from_acct ON record(ledger_id, from_account_id, business_date) WHERE from_account_id IS NOT NULL;
CREATE INDEX ix_record_to_acct ON record(ledger_id, to_account_id, business_date) WHERE to_account_id IS NOT NULL;
CREATE INDEX ix_record_owner ON record(ledger_id, owner_user_id, business_date) WHERE owner_user_id IS NOT NULL;

-- append-only：禁止 UPDATE / DELETE（SQLite 触发器，迁移时一并建）
CREATE TRIGGER trg_record_no_update BEFORE UPDATE ON record
BEGIN SELECT RAISE(ABORT, 'record is append-only'); END;
CREATE TRIGGER trg_record_no_delete BEFORE DELETE ON record
BEGIN SELECT RAISE(ABORT, 'record is append-only'); END;
```

> `ux_record_hash` 的取舍：可用于按 hash 反查，也防止重复写入；同账本重复 hash 概率可忽略。若担心迁移期历史数据冲突，可在实现时去掉，不影响链。  
> `principal_amount` / `interest_amount` 的归一化由应用在写前完成：只填一项则按差额补齐另一项；两项皆空保持 `NULL`（投影按“本金=amount、利息=0”推导）；两项都非空必须满足 `amount = principal + interest`。

### 3.3 hash 的规范内容

- `content_json` 覆盖 **§3.1 表中除 `seq` / `prev_hash` / `hash` 外的全部列**（含 `id`、`reversal_of`、`created_at`、`split_group`、`attachment_hash`；`id` 与 `reversal_of` 虽未在需求 §5.3 快照字段表逐字列出，但属于完整事实，进 hash 才防“改指针不破链”）。
- 序列化：固定按 §3.1 字段顺序输出 JSON 对象；紧凑分隔符（`,` / `:`），无空白；字符串 UTF-8、标准 JSON 转义；整数直接十进制；`NULL` 写 `null`；`tag_snapshots_json` 先按 `id` 升序排序后再写入。
- 拼接：`ascii(seq) + content_json + prev_hash`，UTF-8 编码后 SHA-256，小写 hex。
- 冲红 / 更正的快照：`business_type`、`logical_record_id`、`category`、`asset`、`liability`、`plan`、`special_flag` 等业务字段继承原单；`amount` 冲红取反；`business_date` 冲红与更正默认继承原单（显式改日期才用新日期）；`operation_id` 每次新生成；`logical_record_id` 不变。


### 3.4 账户方向约定（`from_account_id` / `to_account_id`）

为了所有账户余额都能用同一条“转入加、转出减”的公式，**每一类流水都按资金方向填列**，不用负金额表示方向（冲红除外）：

| 业务类型                        | `from_account_id` | `to_account_id` | 备注                                     |
| --------------------------- | ----------------- | --------------- | -------------------------------------- |
| `expense`                   | 付款账户              | 空               | 信用卡消费：付款账户=信用卡，余额变更负                   |
| `income`                    | 空                 | 收款账户            |                                        |
| `refund`                    | 空                 | 退款入账账户          | 默认原支出账户，可改                             |
| `transfer(account_account)` | 转出账户              | 转入账户            | 还款：储蓄→信用卡；取现：信用卡→储蓄/现金                 |
| `transfer(account_asset)`   | 付款账户              | 空               | 买入资产；`asset_id` 非空，`units=total_units` |
| `transfer(asset_account)`   | 空                 | 收款账户            | 提取/卖出；`asset_id` 非空，`units=本次提取笔数`     |
| `transfer(external_in)`     | 空                 | 收款账户            | 借入；可带 `liability_id`                   |
| `opening(account)`          | 期初为负时填（如信用卡欠款）    | 期初为正时填          | 二者恰有其一；金额恒正                            |
| `opening(liability)`        | 空                 | 空               | 只带 `liability_id`，只增负债                 |
| `adjustment`                | 余额调减时填            | 余额调增时填          | 必填原因（`remark_snapshot`）；二者恰有其一         |

> 冲红行继承原单的账户列，只有 `amount` 取反；投影对**所有行**带符号求和，冲红自然抵消。

---

## 4. 其余表定义

### 4.1 `ledger`

| 列                     | 类型      | 约束 / 默认                                                | 说明                                     |
| --------------------- | ------- | ------------------------------------------------------ | -------------------------------------- |
| `id`                  | TEXT    | PK                                                     |                                        |
| `name`                | TEXT    | NOT NULL                                               | 账本名                                    |
| `currency`            | TEXT    | NOT NULL DEFAULT `'CNY'`                               | 账本默认币种（账户可单独带 currency）                |
| `status`              | TEXT    | NOT NULL DEFAULT `'active'`, CHECK `active`/`archived` | 归档后只读                                  |
| `chain_head_seq`      | INTEGER | NOT NULL DEFAULT 0                                     | 最新已入链 seq（**链尾**）                      |
| `chain_head_hash`     | TEXT    | NOT NULL                                               | 最新 hash；空链=创世 hash `SHA256(ledger_id)` |
| `created_by_user_id`  | TEXT    | NOT NULL                                               | 建账操作者；与 owner 分开记录，owner 另有字段 |
| `owner_member_id`     | TEXT    | NULL                                                   | **创建者（所有者）= `ledger_member.id`**；唯一事实来源，建账同事务插 owner 成员后回填；`isOwner` 由此派生，不写入角色 |
| `archived_at`         | INTEGER | NULL                                                   |                                        |
| `archived_by_user_id` | TEXT    | NULL                                                   |                                        |
| `created_at`          | INTEGER | NOT NULL                                               |                                        |
| `updated_at`          | INTEGER | NOT NULL                                               |                                        |

- 无物理/逻辑删除；归档是终态语义。
- 索引：`ux_ledger_owner ON ledger(owner_member_id)`（非空）。
- 每次追加流水：同一事务内 `UPDATE ledger SET chain_head_seq=?, chain_head_hash=?, updated_at=? WHERE id=?`（SQLite 单写者串行 + 应用层事务保证 `seq/prev_hash` 连续）。
- 建账事务：插 `ledger(owner_member_id=NULL)` → 插 `ledger_member(role_code='maintainer')` → 回填 `ledger.owner_member_id` → 从模板整份拷贝 `ledger_role` + `ledger_role_permission`；漏回填由巡检兜底（对齐 daily 的循环引用处理）。
- 账本设置/改名等配置变更写 `ledger_event`。

### 4.2 账本维度角色与权限（对齐 daily 的 `family_role*` / `family_member` 结构）

命名映射（结构/规则照 daily，前缀按本项目改为 `ledger_`）：`family_role_template`→`ledger_role_template`、`family_role_template_permission`→`ledger_role_template_permission`、`family_role`→`ledger_role`、`family_role_permission`→`ledger_role_permission`、`family_member`→`ledger_member`、`family_invite`→`ledger_invite`；daily 的 `family_permission_switch`（旧两列开关模型）不复制。

两个权限维度：**系统维度**（§4.13，`scope='system'`）与**账本维度**（本节，`scope='ledger'`，对应 daily 的 `family`）。两套表、两套判定，统一经 `AccessPolicy.require(userId, code)` 门面按 `scope` 分派，互不继承。

本节的三条硬口径（与 daily 一致）：
1. **创建者 = owner，不占角色**：`ledger.owner_member_id` 是唯一事实来源；`isOwner` 派生不落库；`ledger_member.role_code` 只表达权限档位（创建者默认落 `maintainer` 档，转让/降权后仍保留该档）。禁止用 `role_code='creator'` 当第二份事实。
2. **两层结构**：模板层 `ledger_role_template` + `ledger_role_template_permission`（平台管理员维护，`ledger.role.template` 权限、写 `sys_admin_log`）；实例层 `ledger_role` + `ledger_role_permission`（每账本建账时**整份拷贝**，之后账本内独立改，**不回落模板**，模板后续改不追溯老账本）。
3. **角色是数据**：V1 种子 `maintainer`（维护者）、`auditor`（审计者）；代码不假设只有两个角色（角色名/顺序从表读，读不到显示"未知角色"并记 warn）。

**账本权限点**（`sys_permission.scope='ledger'`；按 daily 的 `scope=family` 映射）：

| perm_code | 含义 | 可开关 | maintainer 默认 | auditor 默认 |
|---|---|:--:|:--:|:--:|
| `record.write` | 记一笔、冲红/更正/删除流水 | ✓ | 1 | 0 |
| `plan.write` | 长期计划/预设/待办确认/跳过/暂停 | ✓ | 1 | 0 |
| `budget.write` | 预算维护 | ✓ | 1 | 0 |
| `asset.write` | 资产记录、买入/提取、定义维护 | ✓ | 1 | 0 |
| `liability.write` | 负债借入/还款/期初/定义维护 | ✓ | 1 | 0 |
| `tag.write` | 标签维护 | ✓ | 1 | 0 |
| `category.write` | 类别维护（建/改名/颜色/停用/套用模板） | ✓ | **0** | 0 |
| `account.write` | 账户维护（建/改名/额度/状态流转） | ✓ | **0** | 0 |
| `member.invite` | 邀请成员 | ✗ | 仅 owner | 0 |
| `member.remove` | 移除成员 | ✗ | 仅 owner | 0 |
| `member.role.write` | 调整成员角色 | ✗ | 仅 owner | 0 |
| `role.permission.write` | 修改账本角色权限矩阵 | ✗ | 仅 owner | 0 |
| `ledger.settings.write` | 账本改名/归档等设置 | ✗ | 仅 owner | 0 |

- **可开关白名单** `SWITCHABLE_LEDGER_PERMS`（代码常量，同 daily 的 `SWITCHABLE_PERMS`）：`record.write`、`plan.write`、`budget.write`、`asset.write`、`liability.write`、`tag.write`、`category.write`、`account.write`。只有这 8 项进模板/实例矩阵并可由 owner 改 `allow`；**仅 owner 项不落角色矩阵**（非 owner 查不到行即拒绝）。审计者是只读角色，其行恒 `allow=0`（应用禁止给 auditor 授写权限）。
- **配置授权** = owner 在 `ledger_role_permission` 把 `category.write` / `account.write` 等开关置 1（逐能力项授权给 maintainer 角色），变更写 `ledger_event`（before/after）。原 `permission_grant` 表被本矩阵取代（授权粒度由"按人"改为"按角色"，与 daily 对齐；同一账本多个 maintainer 共享同一档权限）。
- 业务权限校验顺序：`ledger.owner_member_id == member.id` → 允许；否则按 `(ledger_id, member.role_code, perm_code)` 查 `ledger_role_permission.allow=1`；无行/0 → 拒绝。读视图/审计视图/链校验对所有 active 成员开放，不设权限点。平台管理员（`ROLE_ADMIN`）**不在此链路内**，不因 `is_super` 获得任何账本权限（见 §4.13 边界）。
- 完整种子 INSERT（系统 11 + 账本 13 权限点、2 个模板角色 × 8 项 = 16 行矩阵、系统配置、建账实例化 SQL 与迁移后自检）见 **[seed.sql](seed.sql)**。

**`ledger_role_template`**（模板层·角色）

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | |
| `role_code` | TEXT NOT NULL | 稳定编码：`maintainer` / `auditor` |
| `role_name` | TEXT NOT NULL | 维护者 / 审计者（角色名唯一来源，不写死代码） |
| `is_builtin` | INTEGER NOT NULL DEFAULT 1 | 0/1 |
| `sort_order` | INTEGER NOT NULL DEFAULT 0 | 配置页按此排 |
| `updated_at` | INTEGER NOT NULL | |
| `updated_by_user_id` | TEXT NULL | 平台管理员 |

- 唯一索引：`(role_code)`。

**`ledger_role_template_permission`**（模板层·权限矩阵）

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | |
| `role_code` | TEXT NOT NULL | 关联模板角色 |
| `perm_code` | TEXT NOT NULL | 仅 `SWITCHABLE_LEDGER_PERMS` 的 8 项 |
| `allow` | INTEGER NOT NULL CHECK IN (0,1) | 默认值见上表 |
| `updated_by_user_id` | TEXT NULL | |
| `updated_at` | INTEGER NOT NULL | |

- 唯一索引：`(role_code, perm_code)`。种子：2 角色 × 8 项 = 16 行（审计者全 0）。

**`ledger_role`**（实例层·每账本角色快照）

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | |
| `ledger_id` | TEXT NOT NULL | |
| `role_code` | TEXT NOT NULL | 建账时从模板拷贝 |
| `role_name` | TEXT NOT NULL | 拷贝后不随模板变 |
| `is_builtin` | INTEGER NOT NULL DEFAULT 0 | |
| `sort_order` | INTEGER NOT NULL DEFAULT 0 | |
| `updated_at` | INTEGER NOT NULL | |
| `updated_by_user_id` | TEXT NULL | |

- 唯一索引：`(ledger_id, role_code)`。

**`ledger_role_permission`**（实例层·每账本权限矩阵）

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | |
| `ledger_id` | TEXT NOT NULL | |
| `role_code` | TEXT NOT NULL | 必须在 `ledger_role` 存在 |
| `perm_code` | TEXT NOT NULL | 仅可开关 8 项 |
| `allow` | INTEGER NOT NULL CHECK IN (0,1) | owner 可按 `SWITCHABLE_LEDGER_PERMS` 白名单改 |
| `updated_by_user_id` | TEXT NULL | 执行人 |
| `updated_at` | INTEGER NOT NULL | |

- 唯一索引：`(ledger_id, role_code, perm_code)`。
- 修改单格写 `ledger_event`（`action='role.permission.write'`, target=`ledger_role_permission`）；不允许删除行，只改 `allow`。

**`ledger_member`**（账本成员）

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | |
| `ledger_id` | TEXT NOT NULL | |
| `user_id` | TEXT NOT NULL | |
| `role_code` | TEXT NOT NULL | 必须是本账本 `ledger_role.role_code`（owner 行默认 `maintainer`，仅作档位） |
| `status` | TEXT NOT NULL DEFAULT `'active'` CHECK `active`/`removed` | 移除后保留行 |
| `joined_at` | INTEGER NOT NULL | |
| `removed_at` | INTEGER NULL | |
| `removed_by_user_id` | TEXT NULL | 仅 owner / 末位创建者校验由应用做 |
| `invited_by_user_id` | TEXT NULL | |
| `invite_id` | TEXT NULL | 经 `ledger_invite` 加入时回填 |
| `remark` | TEXT NULL | 仅 owner 可见的私称（对齐 daily V19）；≤20 字，经 `PUT /members/{id}/remark` 写入，不写 `ledger_event` |
| `created_at` / `updated_at` | INTEGER NOT NULL | |
| `deleted_seq` | INTEGER NOT NULL DEFAULT 0 | 移除时置删除时刻（>0） |
| `deleted_at` | INTEGER NULL | |

- 唯一索引：`(ledger_id, user_id, deleted_seq)`（移除后可重新邀请为新逻辑行）；`ix_member_user ON ledger_member(user_id, status, deleted_seq)`（我的账本列表）；`ix_role ON ledger_member(ledger_id, role_code)`。
- 一个账本是**创建者唯一**（`ledger.owner_member_id` 单值，不需要 partial unique index）；移除/退出 owner 前应用校验禁止（`3013` / `3015`）；转让创建者走 `POST /transfer-owner`，只改 `ledger.owner_member_id`（目标须为 active 维护者），不变更 `role_code`。角色与 `isOwner` 分开：不能通过改 `role_code` 造出第二个 owner。

**`ledger_invite`**（入账本邀请，对齐 daily `family_invite`）

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | |
| `ledger_id` | TEXT NOT NULL | |
| `invitee_type` | TEXT NOT NULL CHECK `phone`/`username` | 归一化值：手机号/小写用户名 |
| `invitee_value` | TEXT NOT NULL | |
| `invitee_user_id` | TEXT NULL | 已匹配到账号时填 |
| `remark` | TEXT NULL | 邀请时预填的成员备注（≤20 字，仅 owner 可见）；接受邀请时写入 `ledger_member.remark`（V5 迁移追加） |
| `preset_role_code` | TEXT NOT NULL | 必须是本账本 `ledger_role.role_code`（不可为 creator/owner） |
| `status` | TEXT NOT NULL DEFAULT `'pending'` CHECK `pending`/`accepted`/`expired`/`revoked` | |
| `expire_at` | INTEGER NOT NULL | |
| `created_by_user_id` | TEXT NOT NULL | 仅 owner |
| `created_at` | INTEGER NOT NULL | |
| `accepted_at` | INTEGER NULL | |
| `accepted_member_id` | TEXT NULL | |
| `deleted_seq` | INTEGER NOT NULL DEFAULT 0 | |
| `deleted_at` | INTEGER NULL | |

- 唯一索引：`ux_invite_pending ON ledger_invite(ledger_id, invitee_type, invitee_value) WHERE status='pending' AND deleted_seq=0`；索引 `(invitee_user_id,status)`、`(invitee_value,status)`、`(expire_at) WHERE status='pending'`。
- 接受邀请：插 `ledger_member`（`role_code=preset_role_code`、`remark=invite.remark`），回填 `accepted_member_id`，写 `ledger_event`。

### 4.3 `ledger_event`

| 列                     | 类型               | 说明                                                                                                                                                                                                                                             |
| --------------------- | ---------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `id`                  | TEXT PK          |                                                                                                                                                                                                                                                |
| `ledger_id`           | TEXT NOT NULL    |                                                                                                                                                                                                                                                |
| `actor_user_id`       | TEXT NOT NULL    |                                                                                                                                                                                                                                                |
| `actor_name_snapshot` | TEXT NOT NULL    |                                                                                                                                                                                                                                                |
| `action`              | TEXT NOT NULL    | 账本层配置事件：`member.invite` / `member.join` / `member.remove` / `member.role.write` / `role.permission.write` / `category.create` / `category.rename` / `category.disable` / `tag.*` / `account.status` / `account.credit_limit` / `asset.update` / `ledger.settings.write` / `user.rename` 等 |
| `target_type`         | TEXT NOT NULL    | 配置对象类型                                                                                                                                                                                                                                         |
| `target_id`           | TEXT NULL        | 对象 id                                                                                                                                                                                                                                          |
| `before_json`         | TEXT NULL        | 变更前快照                                                                                                                                                                                                                                          |
| `after_json`          | TEXT NULL        | 变更后快照                                                                                                                                                                                                                                          |
| `created_at`          | INTEGER NOT NULL |                                                                                                                                                                                                                                                |

- append-only（同 `record` 加 UPDATE/DELETE 触发器）；索引 `(ledger_id, created_at, id)`、`(ledger_id, target_type, target_id)`。
- **明确排除** `plan` / `plan_preset` / `pending` / `budget` 的任何变更（计划层不写本表、审计页不可见）。
- 平台侧动作（系统角色分配、系统配置、注册邀请、`ledger_role_template` 模板修改、用户禁用/启用）写 `sys_admin_log`，不写本表。

### 4.4 `checkpoint`

| 列                 | 类型               | 说明                             |
| ----------------- | ---------------- | ------------------------------ |
| `id`              | TEXT PK          |                                |
| `ledger_id`       | TEXT NOT NULL    |                                |
| `seq`             | INTEGER NOT NULL | 固化到的流水 seq                     |
| `chain_hash`      | TEXT NOT NULL    | 该 seq 的链尾 hash                 |
| `balances_json`   | TEXT NOT NULL    | 账户余额快照、资产剩余 units、负债剩余本金等可重建投影 |
| `aggregates_json` | TEXT NOT NULL    | 按 月×类别×人员×收支类型 等预聚合（可选）        |
| `created_at`      | INTEGER NOT NULL |                                |

- 唯一索引 `(ledger_id, seq)`；不入 hash 链；性能加速、非安全锚点；可按策略清理旧节点。

### 4.5 `account`

| 列                           | 类型                               | 约束 / 默认                                                 | 说明                               |
| --------------------------- | -------------------------------- | ------------------------------------------------------- | -------------------------------- |
| `id`                        | TEXT PK                          |                                                         |                                  |
| `ledger_id`                 | TEXT NOT NULL                    |                                                         |                                  |
| `name`                      | TEXT NOT NULL                    |                                                         | 显示/别名                            |
| `type`                      | TEXT NOT NULL                    | CHECK `bank`/`credit_card`/`cash`/`third_party`/`other` |                                  |
| `tail_no`                   | TEXT NULL                        | 4 位                                                     | 尾号                               |
| `currency`                  | TEXT NOT NULL DEFAULT `'CNY'`    |                                                         |                                  |
| `credit_limit`              | INTEGER NULL                     | 分                                                       | 仅信用卡类使用；不进余额公式                   |
| `status`                    | TEXT NOT NULL DEFAULT `'active'` | CHECK `active`/`disabled`/`deleted`                     | `deleted` 终态                     |
| `remark`                    | TEXT NULL                        |                                                         |                                  |
| `created_by_user_id`        | TEXT NOT NULL                    |                                                         |                                  |
| `created_at` / `updated_at` | INTEGER NOT NULL                 |                                                         |                                  |
| `deleted_seq`               | INTEGER NOT NULL DEFAULT 0       |                                                         | 删除时置 >0；须与 `status='deleted'` 同步 |

- 期初余额不写在表上：`opening` 流水才是链上起点；每账户最多一笔 `opening`（有效态约束，应用事务校验；冲红/重记按链规则）。
- 删除前置：当前余额由链投影必须为 0（应用同事务校验）；之后 `status='deleted'`、`deleted_seq>0`。
- 索引 `(ledger_id, deleted_seq, status)`。
- 额度变更写 `ledger_event`。

### 4.6 `asset`

| 列                           | 类型                                | 约束 / 默认                                          | 说明                                                |
| --------------------------- | --------------------------------- | ------------------------------------------------ | ------------------------------------------------- |
| `id`                        | TEXT PK                           |                                                  |                                                   |
| `ledger_id`                 | TEXT NOT NULL                     |                                                  |                                                   |
| `name`                      | TEXT NOT NULL                     |                                                  |                                                   |
| `asset_type`                | TEXT NOT NULL                     | CHECK `wealth`/`stock`/`bond`/`property`/`other` |                                                   |
| `code`                      | TEXT NULL                         |                                                  | 股票/债券代码                                           |
| `cost_amount`               | INTEGER NOT NULL                  | CHECK `>=0`                                      | 买入成本（分）；买入时与 `account_asset` 调拨金额一致               |
| `total_units`               | INTEGER NOT NULL                  | CHECK `>0`                                       | 总笔数/份数/股数                                         |
| `unit_label`                | TEXT NOT NULL DEFAULT `'份'`       |                                                  | 笔/股/张/份                                           |
| `start_date`                | TEXT NULL                         |                                                  | 起息/购置日                                            |
| `end_date`                  | TEXT NULL                         |                                                  | 到期日                                               |
| `expected_return`           | INTEGER NULL                      |                                                  | 预期收益（分，仅展示，不进统计）                                  |
| `meta_json`                 | TEXT NOT NULL DEFAULT `'{}'`      |                                                  | 类型专有描述：如 `address`、`face_value`、`coupon_rate`；不进链 |
| `status`                    | TEXT NOT NULL DEFAULT `'holding'` | CHECK `holding`/`matured`/`sold`/`disposed`      |                                                   |
| `account_id`                | TEXT NULL                         |                                                  | 关联账户（展示用，不作余额来源）                                  |
| `exclude_from_net_worth`    | INTEGER NOT NULL DEFAULT 0        | CHECK IN (0,1)                                   | **只作用于首页总资产展示数**，不进链、不进快照；变更写 `ledger_event`      |
| `remark`                    | TEXT NULL                         |                                                  |                                                   |
| `created_by_user_id`        | TEXT NOT NULL                     |                                                  |                                                   |
| `created_at` / `updated_at` | INTEGER NOT NULL                  |                                                  |                                                   |
| `deleted_seq`               | INTEGER NOT NULL DEFAULT 0        |                                                  |                                                   |

- 一个资产只买一次；`remaining_units` 不存列，按链投影：`total_units − Σ有效提取 transfer(asset_account).units`（实际公式见 §5.3）。
- 索引 `(ledger_id, deleted_seq, status)`、`(ledger_id, asset_type)`。

### 4.7 `liability`

| 列                           | 类型                               | 约束 / 默认                                           | 说明                                                                          |
| --------------------------- | -------------------------------- | ------------------------------------------------- | --------------------------------------------------------------------------- |
| `id`                        | TEXT PK                          |                                                   |                                                                             |
| `ledger_id`                 | TEXT NOT NULL                    |                                                   |                                                                             |
| `name`                      | TEXT NOT NULL                    |                                                   |                                                                             |
| `liability_type`            | TEXT NOT NULL                    | CHECK `mortgage`/`car_loan`/`credit_loan`/`other` |                                                                             |
| `initial_principal`         | INTEGER NOT NULL                 | CHECK `>=0`                                       | 登记本金（分）：存量贷款=期初本金，同事务写 `opening_kind=liability` 流水；新借入=借入本金，同事务写 `transfer(external_in)` 流水；投影以链上记录为准（见 §5.4） |
| `account_id`                | TEXT NULL                        |                                                   | 关联账户                                                                        |
| `owner_user_id`             | TEXT NULL                        |                                                   | 归属人                                                                         |
| `start_date` / `end_date`   | TEXT NULL                        |                                                   | 起止日                                                                         |
| `status`                    | TEXT NOT NULL DEFAULT `'active'` | CHECK `active`/`settled`                          |                                                                             |
| `remark`                    | TEXT NULL                        |                                                   |                                                                             |
| `created_by_user_id`        | TEXT NOT NULL                    |                                                   |                                                                             |
| `created_at` / `updated_at` | INTEGER NOT NULL                 |                                                   |                                                                             |
| `deleted_seq`               | INTEGER NOT NULL DEFAULT 0       |                                                   |                                                                             |

- `remaining_principal` 不存列，按链派生；每次还款 `principal_amount` 不得超过剩余本金（应用校验），提前结清 `principal_amount = 剩余本金`。
- 索引 `(ledger_id, deleted_seq, status)`。

### 4.8 `category` / `category_template` / `tag`

**`category`**

| 列                           | 类型                               | 约束 / 默认                   | 说明            |
| --------------------------- | -------------------------------- | ------------------------- | ------------- |
| `id`                        | TEXT PK                          |                           | 稳定 id，改名不改 id |
| `ledger_id`                 | TEXT NOT NULL                    |                           |               |
| `direction`                 | TEXT NOT NULL                    | CHECK `income`/`expense`  | 收入树/支出树       |
| `parent_id`                 | TEXT NULL                        |                           | 多级            |
| `name`                      | TEXT NOT NULL                    |                           |               |
| `color`                     | TEXT NULL                        |                           | 图表颜色          |
| `sort_order`                | INTEGER NOT NULL DEFAULT 0       |                           |               |
| `status`                    | TEXT NOT NULL DEFAULT `'active'` | CHECK `active`/`disabled` | 停用不物理删除       |
| `created_at` / `updated_at` | INTEGER NOT NULL                 |                           |               |
| `deleted_seq`               | INTEGER NOT NULL DEFAULT 0       |                           |               |

- 唯一索引（有效）：`(ledger_id, direction, IFNULL(parent_id,''), name) WHERE deleted_seq=0`；索引 `(ledger_id, direction, parent_id, sort_order)`。
- 改名/改色写 `ledger_event`（before/after 快照）；历史流水用名称快照，不受影响。

**`category_template`**（平台级预设模板，不属账本）

| 列                           | 类型                                     | 说明                                 |
| --------------------------- | -------------------------------------- | ---------------------------------- |
| `id`                        | TEXT PK                                |                                    |
| `template_key`              | TEXT NOT NULL                          | 模板编码（同一套模板的行共用，如 `family_default`） |
| `template_name`             | TEXT NOT NULL                          | 模板展示名                              |
| `parent_id`                 | TEXT NULL                              | 模板内父节点                             |
| `direction`                 | TEXT NOT NULL CHECK `income`/`expense` |                                    |
| `name`                      | TEXT NOT NULL                          | 类别名                                |
| `color`                     | TEXT NULL                              |                                    |
| `sort_order`                | INTEGER NOT NULL DEFAULT 0             |                                    |
| `created_at` / `updated_at` | INTEGER NOT NULL                       |                                    |

- 索引 `(template_key, direction, parent_id, sort_order)`；建账套用时复制成 `category` 行并重新生成 id，之后与模板无关。
- 种子：`V3__seed_category_templates.sql` 预置 `family_default`（家庭常用）共 28 个节点（收入 6 + 支出 22，含 12 个二级类别）；`GET /api/category-templates` 返回 `categoryCount=28`，建账/手动套用模板幂等。

**`tag`**

| 列                           | 类型                         | 约束 / 默认 | 说明 |
| --------------------------- | -------------------------- | ------- | -- |
| `id`                        | TEXT PK                    |         |    |
| `ledger_id`                 | TEXT NOT NULL              |         |    |
| `name`                      | TEXT NOT NULL              |         |    |
| `color`                     | TEXT NULL                  |         |    |
| `created_at` / `updated_at` | INTEGER NOT NULL           |         |    |
| `deleted_seq`               | INTEGER NOT NULL DEFAULT 0 |         |    |

- 唯一索引（有效）：`(ledger_id, name) WHERE deleted_seq=0`。


### 4.9 `plan`（系列头）

| 列 | 类型 | 约束 / 默认 | 说明 |
|---|---|---|---|
| `id` | TEXT PK | | |
| `ledger_id` | TEXT NOT NULL | | |
| `name` | TEXT NOT NULL | | 系列名（如 房贷） |
| `direction` | TEXT NOT NULL | CHECK `income`/`expense` | 只有 `income`/`expense`，不含 transfer |
| `period` | TEXT NOT NULL | CHECK `month`/`quarter`/`year` | 周期，用于推进业务日期 |
| `total_periods` | INTEGER NULL | CHECK `>0` | 总期数；NULL=无限期 |
| `period_no` | INTEGER NULL | CHECK `>0` | **当前期号（本期待办期号）**：有期号系列非空（如房贷第 13 期），无期号系列（工资/年险）为空；确认或跳过时推进 +1；可手动校正（只影响当前待办及以后，不追溯已入账流水）；与 `pending.period_no` 同值域 |
| `occurrence_no` | INTEGER NOT NULL DEFAULT 1 | CHECK `>0` | 当期待办的内部序号（与 `pending.occurrence_no` 对应）；确认/跳过时 +1 |
| `status` | TEXT NOT NULL DEFAULT `'active'` | CHECK `active`/`paused`/`ended` | 暂停期间不生成/不提醒；`ended` 终态 |
| `paused_at` | INTEGER NULL | | 暂停时刻；恢复时据此顺延下一到期日 |
| `remind_enabled` | INTEGER NOT NULL DEFAULT 1 | CHECK IN (0,1) | 提醒开关 |
| `created_by_user_id` | TEXT NOT NULL | | |
| `created_at` / `updated_at` | INTEGER NOT NULL | | |
| `deleted_seq` | INTEGER NOT NULL DEFAULT 0 | | |

- CHECK：`(status='paused' AND paused_at IS NOT NULL) OR (status<>'paused' AND paused_at IS NULL)`；CHECK `total_periods IS NULL OR period_no IS NULL OR period_no <= total_periods`（超期由应用停止生成，不靠 CHECK 拦）。
- 索引 `(ledger_id, deleted_seq, status)`。
- **期号口径**：`plan.period_no` 就是当前期号（当前待确认的这一期），**不是"下期期号"**；"下一期待办期号"不落库，在确认/跳过事务里用 `period_no + 1` 算出来，写入新 `pending.period_no` 并回写 `plan.period_no`。无期号系列 `period_no` 恒空，只推 `occurrence_no`。
- **手动校正**：用户改 `plan.period_no`（或 `occurrence_no`）只调整计划层游标；若当前有未确认 `pending`，同步改它的 `period_no`/`occurrence_no`（未入链、不改其金额/内容），已入账的 `record` 一律不动；不改历史。
- 需求 §7.5 的 `current_period` 与 `period_no` 语义完全重合（都是"当前期号，可改，只影响下一笔"）：**只保留 `period_no` 一列作为唯一事实**，不再建 `current_period`；接口/DTO 如需 `currentPeriod` 字段，直接返回 `plan.period_no`，不落第二列。若界面要显示"已入账到第几期"，查最近有效 `record.period_no`（不是另建列）。
- 计划头/预设/待办的任何变更**不写 `ledger_event`**，审计页不可见。

### 4.10 `plan_preset`（按期预设）

| 列 | 类型 | 约束 / 默认 | 说明 |
|---|---|---|---|
| `id` | TEXT PK | | |
| `ledger_id` | TEXT NOT NULL | | |
| `plan_id` | TEXT NOT NULL | | 系列头 |
| `period_no` | INTEGER NULL | CHECK `>0` | **有期号系列的目标期号**（与 `plan.period_no`/`pending.period_no` 同值域，可提前维护未来任意期，如第 12 期） |
| `occurrence_no` | INTEGER NULL | CHECK `>0` | **无期号系列的目标内部序号**（与 `plan.occurrence_no`/`pending.occurrence_no` 同值域） |
| `amount` | INTEGER NULL | CHECK `<>0` | 覆盖金额（分）；NULL=继承上一笔 |
| `category_id` | TEXT NULL | | 覆盖类别 |
| `account_id` | TEXT NULL | | 覆盖账户；生成流水时按 direction 映射到 `from/to_account_id` |
| `owner_user_id` | TEXT NULL | | 覆盖归属人 |
| `tag_ids_json` | TEXT NULL | | 覆盖标签 id 数组（JSON `["id1","id2"]`）；生成记录时解析为名称快照 |
| `remark` | TEXT NULL | | 覆盖摘要/备注 |
| `liability_id` | TEXT NULL | | 覆盖关联负债 |
| `principal_amount` / `interest_amount` | INTEGER NULL | | 覆盖本息 |
| `cleared_fields` | TEXT NOT NULL DEFAULT `'[]'` | | 显式清空字段名 JSON 数组（如 `["tags","account_id","owner_user_id","remark","liability_id","principal_amount","interest_amount"]`）；只有列在此处的字段才不继承 |
| `created_at` / `updated_at` | INTEGER NOT NULL | | |
| `deleted_seq` | INTEGER NOT NULL DEFAULT 0 | | |

- 表级 CHECK：`(period_no IS NOT NULL AND occurrence_no IS NULL) OR (period_no IS NULL AND occurrence_no IS NOT NULL)`（有期号系列只填 `period_no`；无期号系列只填 `occurrence_no`；与所属 `plan.period_no` 是否为空保持一致，应用校验）。
- 唯一索引（有效）：
  `CREATE UNIQUE INDEX ux_plan_preset_period ON plan_preset(plan_id, period_no) WHERE period_no IS NOT NULL AND deleted_seq=0;`
  `CREATE UNIQUE INDEX ux_plan_preset_occ ON plan_preset(plan_id, occurrence_no) WHERE occurrence_no IS NOT NULL AND deleted_seq=0;`
- **关联关系**：`plan_preset` 不挂 `plan.period_no` 的当前值（当前值会变），而是按 `(plan_id + 目标期号)` 唯一；有期号系列生成某期（`pending.period_no = N`）时按 `(plan_id, period_no=N)` 查预设，无期号系列按 `(plan_id, occurrence_no=N)` 查。`period_key` 字符串列取消，改为两列显式目标键，值域就是 `plan.period_no` / `plan.occurrence_no`。
- 语义：`NULL` = 继承；要清空必须写 `cleared_fields`；无该期预设行 = 整笔继承上一笔已入账流水（含金额）。
- 修改预设不影响已入账流水与已生成待办（快照独立）。

### 4.11 `pending`（链外待办）

| 列 | 类型 | 约束 / 默认 | 说明 |
|---|---|---|---|
| `id` | TEXT PK | | |
| `ledger_id` | TEXT NOT NULL | | |
| `plan_id` | TEXT NOT NULL | | 必有系列头 |
| `occurrence_no` | INTEGER NOT NULL | CHECK `>0` | 内部序号；`(plan_id, occurrence_no)` 唯一 |
| `period_no` | INTEGER NULL | CHECK `>0` | 业务期号（无期号系列为空） |
| `direction` | TEXT NOT NULL | CHECK `income`/`expense` | 生成时的方向快照（计划头改方向不追溯本条） |
| `business_date` | TEXT NOT NULL | | 到期/业务日期；暂停冻结保留，恢复顺延 |
| `amount` | INTEGER NOT NULL | CHECK `<>0` | 金额（分） |
| `category_id` | TEXT NULL | | 类别 |
| `account_id` | TEXT NULL | | 账户（按 direction 映射为转出/转入） |
| `owner_user_id` | TEXT NULL | | 归属人 |
| `tag_ids_json` | TEXT NOT NULL DEFAULT `'[]'` | | 标签 id 数组 |
| `remark` | TEXT NULL | | 摘要/备注 |
| `liability_id` | TEXT NULL | | 关联负债 |
| `principal_amount` / `interest_amount` | INTEGER NULL | | 本息 |
| `status` | TEXT NOT NULL DEFAULT `'pending'` | CHECK `pending`/`frozen`/`confirmed`/`skipped` | `frozen`=计划暂停时冻结；`confirmed`=已入链；`skipped`=跳过 |
| `record_id` | TEXT NULL | | 确认后生成流水的物理 id |
| `logical_record_id` | TEXT NULL | | 确认后生成流水的逻辑单号 |
| `created_at` / `updated_at` | INTEGER NOT NULL | | |
| `deleted_seq` | INTEGER NOT NULL DEFAULT 0 | | |

- 唯一索引：`ux_pending_plan_occ ON pending(plan_id, occurrence_no)`（全局唯一，包括历史）;
  **活跃唯一**：`ux_pending_active ON pending(plan_id) WHERE deleted_seq=0 AND status IN ('pending','frozen')`——数据库直接保证“每系列任一时刻最多一条活跃待办”。
- 确认事务：`pending → confirmed`（写 `record_id`/`logical_record_id`） + 插入 `record`（正常单，继承逻辑单） + 同系列生成下一条 `pending`（按 `plan_preset` / 无预设继承上一笔取值；`occurrence_no + 1`；有期号系列 `period_no = 当期 + 1`，无期号保持 NULL） + 把 `plan.occurrence_no` / `plan.period_no` 更新为下一期目标，全部在一个事务。
- 跳过/删除：`status='skipped'` 或 `deleted_seq>0`，不生成流水；同事务推进 `plan.occurrence_no`（有期号连 `plan.period_no` 一起 +1）并生成下一条（否则系列停摆）。
- 待办不在 hash 链、不计统计、不进审计；变更不写 `ledger_event`。

### 4.12 `budget`

| 列 | 类型 | 约束 / 默认 | 说明 |
|---|---|---|---|
| `id` | TEXT PK | | |
| `ledger_id` | TEXT NOT NULL | | |
| `period_type` | TEXT NOT NULL | CHECK `month`/`year` | |
| `period_key` | TEXT NOT NULL | | `YYYY-MM` 或 `YYYY` |
| `direction` | TEXT NOT NULL | CHECK `income`/`expense` | 支出预算/收入预算 |
| `category_id` | TEXT NULL | | NULL=该方向总预算；非空=某类别（父/子独立） |
| `amount` | INTEGER NOT NULL | CHECK `>=0` | 预算目标（分） |
| `created_by_user_id` | TEXT NOT NULL | | |
| `created_at` / `updated_at` | INTEGER NOT NULL | | |
| `deleted_seq` | INTEGER NOT NULL DEFAULT 0 | | |

- 唯一索引（有效，覆盖 NULL 类别）：
  `CREATE UNIQUE INDEX ux_budget_key ON budget(ledger_id, period_type, period_key, direction, IFNULL(category_id,'')) WHERE deleted_seq = 0;`
- 父子独立、不自动汇总；预算实际按 §5.5 的净额公式按 周期×类别 聚合。
- 预算变更**不写 `ledger_event`**，审计页不可见。

### 4.13 平台账号与系统维度 RBAC（对齐 daily §2–§3 做全）

**两个权限维度**：系统维度（本节）与账本维度（§4.2）。统一经 `AccessPolicy.require(userId, code)` 判定，`sys_permission.scope` 标明走哪条链路：
- `scope='system'`：用户 → `sys_role` → `sys_role_permission`；`is_super=1`（仅 `ROLE_ADMIN`）直接短路放行。
- `scope='ledger'`：`ledger.owner_member_id`（创建者短路）→ `ledger_role_permission`（§4.2）。
- 前端只拿能力位布尔（如 `isAdmin`、`isOwner`）用于渲染，**不作服务端判定依据**；接口层统一 `require`。
- 无 Spring Security；本项目的 `sys_user` / `sys_user_identity` / `sys_role` 等表结构与规则对齐 daily，主键按本项目约定改为 TEXT ULID。daily 的 `family` 在本文即 `ledger`。
- **两维度互不继承 / 平台管理员在账本内不高于创建者**：平台管理员（`ROLE_ADMIN`）不因 `is_super` 获得任何 `scope='ledger'` 权限，也不是任何账本的默认成员；要进入某个账本须由该账本 owner 用 `ledger_invite` 以 `maintainer`/`auditor` 邀请加入（对齐 daily「平台管理员在家庭内不高于创建者」）。平台管理员能发的是平台级**注册邀请**（`invite.manage`），与账本邀请（`member.invite`，仅 owner）是两回事。

**`sys_user`**（账户主体，不含登录凭证）

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | |
| `username` | TEXT NOT NULL | 4–20 位小写字母/数字/下划线，字母开头；默认 `user_`+8 位随机；自助可改 1 次；保留字（`admin`/`support`/`official` 等）禁止自助注册与改名，仅系统自举可建 `admin` |
| `nickname` | TEXT NOT NULL DEFAULT `''` | 可改、不唯一 |
| `status` | TEXT NOT NULL DEFAULT `'pending'` CHECK `pending`/`active`/`disabled` | 首登激活；管理员禁/启用 |
| `register_source` | TEXT NOT NULL DEFAULT `'self'` CHECK `self`/`admin`/`invite` | |
| `register_scene` | TEXT NULL | 小程序 scene，渠道分析 |
| `username_change_count` | INTEGER NOT NULL DEFAULT 0 | ≥1 禁止自助改 |
| `disabled_at` | INTEGER NULL | 注销/停用申请时间（对齐 daily V5） |
| `token_version` | INTEGER NOT NULL DEFAULT 0 | 禁用/换绑时递增，旧 token 立即失效（对齐 daily V8） |
| `registered_at` | INTEGER NOT NULL | |
| `activated_at` / `last_login_at` | INTEGER NULL | |
| `deleted_seq` | INTEGER NOT NULL DEFAULT 0 | |
| `deleted_at` | INTEGER NULL | |
| `deleted_by_user_id` | TEXT NULL | |

- 唯一索引：`(username, deleted_seq)`；索引 `(status, registered_at DESC) WHERE deleted_seq=0`、`(disabled_at) WHERE disabled_at IS NOT NULL AND deleted_seq=0`。

**`sys_user_identity`**（登录凭证，一行一种方式）

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | |
| `user_id` | TEXT NOT NULL | |
| `provider` | TEXT NOT NULL CHECK `miniapp`/`wechat_union`/`phone`/`email`/`password` | `password` = 密码登录凭证（对齐 daily B16） |
| `identifier` | TEXT NOT NULL CHECK `identifier <> ''` | `miniapp`=`{appid}_{openid}`；`wechat_union`=UnionID 原值；`phone`=11 位；`email`=小写；**`password`=`sys_user.id` 文本**（挂账号不挂用户名，改名/换绑不影响） |
| `credential` | TEXT NULL | `password` 必非空：`pbkdf2$210000$<salt hex>$<hash hex>`（PBKDF2-HMAC-SHA256，迭代次数在串内）；其余凭证为 NULL |
| `allow_login` | INTEGER NOT NULL DEFAULT 1 CHECK IN (0,1) | 行级登录开关 |
| `verified` | INTEGER NOT NULL DEFAULT 0 CHECK IN (0,1) | |
| `verified_at` / `last_login_at` | INTEGER NULL | |
| `created_at` | INTEGER NOT NULL | |
| `deleted_seq` | INTEGER NOT NULL DEFAULT 0 | |
| `deleted_at` | INTEGER NULL | |

- 唯一索引：`(provider, identifier, deleted_seq)`；索引 `(user_id, provider, deleted_seq)`；部分唯一 `ux_identity_phone ON sys_user_identity(user_id) WHERE provider='phone' AND allow_login=1 AND deleted_seq=0`（一个用户最多 1 条可登录手机号凭证）。
- 表级 CHECK：`provider <> 'password' OR (identifier = user_id AND credential IS NOT NULL)`。
- `password` 凭证因 `identifier = user_id`，由 `(provider, identifier, deleted_seq)` 天然保证每用户最多 1 条有效密码凭证；改密/补密走 `ON CONFLICT(provider, identifier, deleted_seq) DO UPDATE`（更新 `credential` 并置 `allow_login=1, verified=1`）。

**`sys_role`**（系统角色）

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | |
| `role_code` | TEXT NOT NULL | `ROLE_ADMIN` / `ROLE_NORMAL`（结构支持任意新增角色） |
| `role_name` | TEXT NOT NULL | 系统管理员 / 普通用户 |
| `is_system` | INTEGER NOT NULL DEFAULT 0 CHECK IN (0,1) | 1=禁删、禁改权限集，只可改名（**不是**超管标识） |
| `is_super` | INTEGER NOT NULL DEFAULT 0 CHECK IN (0,1) | 唯一超管标识，仅 `ROLE_ADMIN=1`（对齐 daily V15） |
| `remark` | TEXT NULL | |
| `created_at` | INTEGER NOT NULL | |
| `deleted_seq` | INTEGER NOT NULL DEFAULT 0 | |
| `deleted_at` | INTEGER NULL | |

- 唯一索引：`(role_code, deleted_seq)`。
- 种子：`ROLE_ADMIN`（`is_system=1,is_super=1`）、`ROLE_NORMAL`（`is_system=1,is_super=0`）。不种 daily 的 `ROLE_MEMBER`（本项目 V1 无会员/配额）与 `ROLE_AUDITOR`（那是 daily 内容审核角色；账本审计者是 §4.2 的 ledger 角色）。完整 INSERT、`ROLE_ADMIN` 全授 11 项 / `ROLE_NORMAL` 仅 `ledger.create`、系统配置 8 键、校验 SQL 与首个管理员说明见 **[seed.sql](seed.sql)**。

**`sys_permission`**（权限字典）

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | |
| `perm_code` | TEXT NOT NULL | 唯一 |
| `perm_name` | TEXT NOT NULL | |
| `scope` | TEXT NOT NULL CHECK `system`/`ledger` | daily 的 `family` 映射为 `ledger` |
| `perm_group` | TEXT NOT NULL | 界面分组 |
| `is_sensitive` | INTEGER NOT NULL DEFAULT 0 CHECK IN (0,1) | 仅 `scope='system'` 有意义 |
| `sort_no` | INTEGER NOT NULL DEFAULT 0 | |

- 唯一索引：`(perm_code)`；索引 `(scope, perm_group, sort_no)`。
- **系统权限点种子**（`scope='system'`）：

| perm_code | 名称 | 默认授予 |
|---|---|---|
| `ledger.create` | 创建账本 | `ROLE_NORMAL`、`ROLE_ADMIN` |
| `admin.overview` | 查看管理端概览 | `ROLE_ADMIN`（V4 迁移补） |
| `user.view` | 查看用户 | `ROLE_ADMIN` |
| `user.disable` | 禁用/启用用户 | `ROLE_ADMIN` |
| `user.role.assign` | 分配系统角色 | `ROLE_ADMIN` |
| `user.capability.override` | 覆盖用户能力 | `ROLE_ADMIN` |
| `invite.manage` | 注册邀请管理 | `ROLE_ADMIN` |
| `config.read` | 查看系统配置 | `ROLE_ADMIN` |
| `config.registration.write` | 注册开关与邀请参数 | `ROLE_ADMIN` |
| `config.sms.write` | 短信频控 | `ROLE_ADMIN` |
| `admin.log.view` | 查看系统审计日志 | `ROLE_ADMIN` |
| `ledger.role.template` | 账本角色模板维护 | `ROLE_ADMIN` |

- **账本权限点**（`scope='ledger'`）共 13 个：见 §4.2 表；其中 8 个可开关项进 `ledger_role_template_permission`，5 个仅 owner 项不进行列（非 owner 无行即拒绝）。
- 判定：`AccessPolicy.require(userId, code)` —— `is_super` → 角色码命中 → `sys_role_permission` 权限码命中 → 拒绝（对齐 daily 统一鉴权 A2–A3）。

**`sys_user_role`**

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | |
| `user_id` | TEXT NOT NULL | |
| `role_id` | TEXT NOT NULL | 必须存在 `sys_role` |
| `granted_by_user_id` | TEXT NULL | |
| `granted_at` | INTEGER NOT NULL | |
| `deleted_seq` | INTEGER NOT NULL DEFAULT 0 | |
| `deleted_at` | INTEGER NULL | |

- 唯一索引：`(user_id, role_id, deleted_seq)`；索引 `(role_id, deleted_seq)`（数管理员人数）。至少保留一个 active 的 `ROLE_ADMIN`：应用在移除/禁用前同事务 `COUNT` 校验。

**管理员自举与密码登录（对齐 daily B15–B18 / K37–K40）**

- **启动自举**（`AdminBootstrapRunner`：应用启动时执行，不是 SQL 种子、不写真实凭据；三种情况按序）：
  1. 存在持 `ROLE_ADMIN` 的用户但没有 `provider='password'` 凭证 → 为其补一个随机密码并打印控制台（升级路径，不补则老管理员重启后登不进来）；
  2. 已有管理员且有密码 → **什么都不做**（每次重启都打新密码 = 日志翻一遍就有一堆有效密码）；
  3. 一个管理员都没有 → 同事务写入：`sys_user`（`username='admin'`，被占则 `admin2`…`admin99`；`status='active'`；`register_source='admin'`；`nickname=''`）+ `sys_user_identity(provider='password', identifier=user_id, credential=哈希, allow_login=1, verified=1)` + `sys_user_role(ROLE_ADMIN, granted_by_user_id=NULL)`，写 `sys_admin_log`。随机密码 **16 位**、字符集 `ABCDEFGHJKMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789`（去掉 `0O1ILl`，便于从日志手抄），**只在控制台日志打印一次**，登录后应立即改密。
- **密码哈希**（零第三方依赖，对齐 daily K37）：JDK 自带 `PBKDF2WithHmacSHA256`，210000 次迭代、16 字节盐、256 bit；存 `pbkdf2$210000$<salt hex>$<hash hex>`，迭代次数在串内（将来调高不影响老密码）；校验用常量时间比较，格式不认识按不匹配处理（不抛 500）。
- **密码登录 `POST /api/auth/login/password`**（对齐 daily K38/K39）：
  - 所有失败（用户名不存在 / 密码错 / 账号停用）报**同一错误码与文案**；用户名不存在时仍对 `dummyCredential` 跑一次哈希（防时序枚举）；
  - 账号状态（`disabled`/已删）在密码校验**之后**才判；成功签发 token（带 `token_version`）；
  - 只**限速**、不锁账号（进程内限流，单实例前提；多实例须换共享存储）；禁用/换绑时 `token_version+1`，旧 token 立即失效。
- **注册邀请不能产生管理员**：`registration_invite` 兑换只授 `ROLE_NORMAL`；`channel` 仅 `code`/`phone`，不设 `admin` 通道（daily 已用自举随机密码取代激活码）。
- **至少一位管理员（下限，应用层事务保证）**：
  - 不能停用自己、不能取消自己的 `ROLE_ADMIN`（先判这条，避免"唯一管理员停用自己"被报成"最后一个"）；
  - 最后一个 active 且持 `ROLE_ADMIN` 的用户不可停用、不可取消 `ROLE_ADMIN`（`COUNT(active 且持 ROLE_ADMIN) <= 1` 即拒绝）；计数在事务内实时查，不信前端传来的 `lastAdmin`、不缓存；
  - 角色分配**全量替换且不可清空**（至少保留一个角色）；幂等（目标一致直接返回、不写审计）；
  - 禁用/解禁 CAS 更新 `status`（并发冲突返回冲突码，重读一致按成功），禁用同时 `token_version+1`；`sys_admin_log` 记 `user.status.update` / `user.role.update`。
  - 下限跨行，不能由单个 CHECK 表达，靠应用事务守；不自动修复（理论上 3018 拦截后不会到 0），可加每日巡检告警（daily 未做，可选）。

**`sys_role_permission`**

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | |
| `role_id` | TEXT NOT NULL | |
| `perm_id` | TEXT NOT NULL | |
| `deleted_seq` | INTEGER NOT NULL DEFAULT 0 | |
| `deleted_at` | INTEGER NULL | |

- 唯一索引：`(role_id, perm_id, deleted_seq)`；种子：`ROLE_ADMIN` 授予全部 `scope='system'` 权限（3 个基础角色权限集锁定；`is_super` 仍先短路），`ROLE_NORMAL` 仅 `ledger.create`。

**`sys_user_capability`**（用户级能力覆盖，对齐 daily）

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | |
| `user_id` | TEXT NOT NULL | |
| `cap_code` | TEXT NOT NULL | 如 `max_ledgers`（-1=不限）；V1 无配额项，结构先备 |
| `cap_value` | INTEGER NOT NULL | |
| `updated_by_user_id` | TEXT NULL | |
| `updated_at` | INTEGER NOT NULL | |

- 唯一索引：`(user_id, cap_code)`；覆盖更新，不做逻辑删除。

**`system_config`**

| 列 | 类型 | 说明 |
|---|---|---|
| `config_key` | TEXT PK | |
| `config_value` | TEXT NOT NULL | |
| `value_type` | TEXT NOT NULL DEFAULT `'string'` CHECK `string`/`int`/`bool` | 避免把 `'false'`/`30` 当字符串猜 |
| `remark` | TEXT NULL | |
| `updated_by_user_id` | TEXT NULL | |
| `updated_at` | INTEGER NOT NULL | |

- 种子键：`registration_open=false`、`registration_invite_channels=code`、`registration_invite_ttl_hours=24`、`registration_invite_max_uses=1`、`sms_interval_seconds=60`、`sms_daily_per_phone=5`、`sms_hourly_per_ip=10`、`sms_daily_total_alert=500`。
  - V4 迁移把既有库的 `registration_invite_channels` 由 `code` 更新为 `code,phone`（手机号邀请默认开放）；应用侧配置缺省值也按 `code,phone` 处理。

**`sys_admin_log`**（平台侧管理员操作审计，append-only）

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | |
| `operator_user_id` | TEXT NOT NULL | |
| `target_type` | TEXT NOT NULL | `user` / `role` / `config` / `registration_invite` / `ledger_role_template` 等 |
| `target_id` | TEXT NULL | |
| `action` | TEXT NOT NULL | 如 `user.disable` / `user.role.assign` / `config.write` / `invite.create` / `invite.revoke` / `ledger_role_template.write` |
| `before_json` / `after_json` | TEXT NULL | |
| `request_id` | TEXT NULL | |
| `created_at` | INTEGER NOT NULL | |

- 索引：`(created_at DESC)`、`(target_type, target_id)`；append-only 触发器。

**`user_pref`**

| 列 | 类型 | 说明 |
|---|---|---|
| `user_id` | TEXT PK | |
| `open_reversal_chain_on_tap` | INTEGER NOT NULL DEFAULT 0 CHECK IN (0,1) | 明细点开是否自动展开冲红链 |
| `updated_at` | INTEGER NOT NULL | |

**准入支撑表（对齐 daily §3 / V4）**

**`registration_invite`**（平台级注册邀请，与账本邀请无关）

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | |
| `code` | TEXT NOT NULL | 8 位去混淆字符集（无 `0O1IL`）；展示与管理端可读 |
| `channel` | TEXT NOT NULL CHECK `code`/`phone` | `code`=邀请码兑换；`phone`=绑定手机号 |
| `target_value` | TEXT NULL | `phone` 时为该手机号；`code` 时为 NULL |
| `max_uses` | INTEGER NOT NULL DEFAULT 1 | 剩余名额 = `max_uses - used_count` |
| `used_count` | INTEGER NOT NULL DEFAULT 0 | CAS 兑换 |
| `status` | TEXT NOT NULL DEFAULT `'pending'` CHECK `pending`/`revoked` | 过期由 `expire_at` 现算，不存 `expired` |
| `expire_at` | INTEGER NOT NULL | |
| `created_by_user_id` | TEXT NOT NULL | 平台管理员 |
| `created_at` | INTEGER NOT NULL | |
| `deleted_seq` | INTEGER NOT NULL DEFAULT 0 | |
| `deleted_at` | INTEGER NULL | |

- 唯一索引：`(code, deleted_seq)`；索引 `(status, expire_at) WHERE deleted_seq=0`、`(channel, target_value) WHERE target_value IS NOT NULL`。

**`registration_invite_use`**

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | |
| `invite_id` | TEXT NOT NULL | |
| `user_id` | TEXT NOT NULL | |
| `used_at` | INTEGER NOT NULL | |

- 唯一索引：`(invite_id, user_id)`（同一人同一码只留一条）。

**登录/短信支撑（对齐 daily §3，字段按本项目 TEXT 主键）**

| 表 | 字段要点 |
|---|---|
| `login_session` | `id PK`、`ticket`（唯一）、`appid`、`openid`、`unionid NULL`、`phone NULL`、`user_id NULL`、`stage`（`created`/`sms_sent`/`done`）、`created_at`、`expire_at`、`consumed_at NULL`；索引 `expire_at` |
| `sms_code` | `id PK`、`phone`、`scene`（`login`/`bind`）、`code_hash`（哈希，不存明文）、`ticket NULL`、`expire_at`、`verify_fail_count DEFAULT 0`、`used_at NULL`、`request_ip NULL`、`created_at`；索引 `(phone, scene, created_at DESC)`、`expire_at` |
| `sms_send_log` | `id PK`、`phone`、`scene`、`provider`（实际通道 `log`/`aliyun`；列默认值 `tencent` 为早期迁移遗留，写入代码总会显式给值）、`result`（`ok`/`fail`）、`provider_msg_id NULL`、`error_code NULL`、`request_ip NULL`、`created_at`；索引 `(phone, created_at DESC)`、`(request_ip, created_at DESC)`、`(created_at)`。频控四道只统计 `result='ok'` 的行 |

> 频控四道（同号 60s 1 条 / 同号 24h ≤5 条 / 同 IP 1h ≤10 条 / 全站日上限告警）参数全部读 `system_config`；验证码 5 分钟有效、错 5 次作废。完整的微信静默登录顺序、手机号占用/unionid 冲突拦截沿用 daily §01 的判定表，不在本表重复。

### 4.14 可选投影缓存 `account_balance_cache`

| 列 | 类型 | 说明 |
|---|---|---|
| `ledger_id` / `account_id` | TEXT | 复合主键 |
| `balance` | INTEGER | 快照余额（分） |
| `last_seq` | INTEGER | 覆盖到的流水 seq |
| `updated_at` | INTEGER | |

- **可重建、非事实源**；V1 可不建，读取时按 checkpoint + 后续流水增量算；若启用只在 checkpoint 刷新时重建，**绝不在记账事务中与流水双写**。

### 4.15 账单导入（V6 / V7 / V8）`import_batch` / `import_item` / `import_rule`

> 契约见 `docs/api/import.md`。不改 `record`（hash 覆盖全部列）；来源追溯只在本组表，按 `record_logical_id` 关联逻辑单。

**`import_batch`**（一次确认入账 = 一条批次，落在入口账本）

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | ULID |
| `ledger_id` | TEXT NOT NULL | 入口账本（路径账本） |
| `source` | TEXT NOT NULL | CHECK IN (`wechat`,`alipay`) |
| `file_name` | TEXT NULL | 上传文件名（≤120） |
| `period_start` / `period_end` | TEXT NULL | 本批 `business_date` 最小值 / 最大值（`YYYY-MM-DD`） |
| `total_rows` / `imported_rows` / `skipped_rows` / `duplicate_rows` | INTEGER NOT NULL DEFAULT 0 | 提交总数 / 入账 / 跳过 / 重复（含跨账本） |
| `actor_user_id` | TEXT NOT NULL | 操作人 |
| `actor_name_snapshot` | TEXT NOT NULL | 操作人名称快照 |
| `created_at` | INTEGER NOT NULL | UTC 毫秒 |

索引：`ix_import_batch_ledger(ledger_id, created_at)`。

**`import_item`**（每行账单的最终去向；入账后记逻辑单号，跳过也留痕）

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | ULID |
| `batch_id` | TEXT NOT NULL | 最近一次处理该行的 `import_batch.id` |
| `ledger_id` | TEXT NOT NULL | 行实际入账/跳过所在账本（可 ≠ 入口账本） |
| `source` | TEXT NOT NULL | CHECK IN (`wechat`,`alipay`) |
| `external_key` | TEXT NOT NULL | 去重键：`no:<交易单号>:<o|i|t>` 或 `h:<sha256 前 40 位>` |
| `external_no` | TEXT NULL | 清洗后的交易单号（退款反查原支出用） |
| `action` | TEXT NOT NULL | CHECK IN (`expense`,`income`,`transfer`,`refund`,`skip`) |
| `record_logical_id` | TEXT NULL | 入账行的逻辑单号（跨冲红/更正稳定；skip 行为 NULL） |
| `business_date` | TEXT NULL | 入账业务日期（skip 行按提交值留痕，可空） |
| `amount` | INTEGER NULL | 入账金额分（skip 行可空） |
| `created_at` | INTEGER NOT NULL | 最近更新时间（UTC 毫秒） |

约束：`CHECK ((action='skip' AND record_logical_id IS NULL) OR (action<>'skip' AND record_logical_id IS NOT NULL))`；唯一索引 `ux_import_item_key(ledger_id, source, external_key)`；索引 `ix_import_item_batch(batch_id)`、`ix_import_item_no(ledger_id, source, external_no)`。
- 已有 `skip` 行再次提交且改为入账 → 原地更新该行（`batch_id` / `action` / `record_logical_id` / `business_date` / `amount` / `created_at`）；已入账行再出现一律计 `duplicate`，不改写。
- 是否为「已入账」= `action <> 'skip'`；预览时 `skip` 行再出现标 `prevSkipped`（可恢复），其余标 `duplicate`。

**`import_rule`**（导入映射记忆，按账本；V7 起可分「账本共享」与「仅自己」；V8 起支持「默认跳过」规则）

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | TEXT PK | ULID |
| `ledger_id` | TEXT NOT NULL | 账本 |
| `rule_type` | TEXT NOT NULL | CHECK IN (`account`,`category`,`owner`,`skip`)（V8 重建表放开 `skip`） |
| `match_field` | TEXT NOT NULL | CHECK IN (`pay_method`,`keyword`)；`account` / `skip` ⇒ 必须 `pay_method`；`category` ⇒ 必须 `keyword` |
| `match_key` | TEXT NOT NULL | 匹配文本（≤64） |
| `target_id` | TEXT NULL | 账户 id / 类别 id / 成员 userId；`owner` 为 NULL 表示「公共」；`skip` 必须为 NULL；`account` / `category` 必填 |
| `scope_user_id` | TEXT NOT NULL DEFAULT '' | V7：规则作用域；`''`（空串）= 账本共享（所有成员可见、命中）；非空 = 仅该 userId 可见、命中（须为账本成员）。用空串而非 NULL，使唯一索引对共享规则同样生效 |
| `created_by_user_id` | TEXT NULL | 创建人（仅审计，不参与可见性；与 `scope_user_id` 分开） |
| `created_at` / `updated_at` | INTEGER NOT NULL | UTC 毫秒 |

约束：`CHECK (rule_type <> 'account' OR match_field = 'pay_method')`、`CHECK (rule_type <> 'category' OR match_field = 'keyword')`、`CHECK (rule_type <> 'skip' OR match_field = 'pay_method')`、`CHECK (rule_type = 'owner' OR rule_type = 'skip' OR target_id IS NOT NULL)`、`CHECK (rule_type <> 'skip' OR target_id IS NULL)`；唯一索引 `ux_import_rule(ledger_id, scope_user_id, rule_type, match_field, match_key)`（V7 重建；同账本同作用域同键覆盖更新 `target_id`/`updated_at`，保留原 `id`；同一键可同时存在一条共享规则与各成员各自的私有规则）；索引 `ix_import_rule_scope(ledger_id, scope_user_id)`。
可见性与优先级：查询 `scope_user_id IN ('', 当前用户)`；同一 `(rule_type, match_field, match_key)` 共享与私有并存时**私有优先**（类别规则同长关键词时私有也先命中）。`V7` 之前的历史规则迁移后 `scope_user_id=''`，即共享。`skip` 规则（V8，支付方式→默认跳过，`target_id` 为空）命中时预览把该行 `action` 置 `skip` 并加 `ruleSkip` flag，保留原方向建议与 `origAction`，用户可在预览改回入账。

---

## 5. 投影与统计口径（全部从链上记录推导）

统一前提：**投影对 `record` 全部行带符号求和**（冲红行金额为负，天然抵消；不另设状态列）。

### 5.1 当前有效流水（明细页）

```
同一 logical_record_id 下：
  被有效 reversal 指向的物理记录失效
  未被冲销的 normal / correction 即当前有效态
```
`reversal_of` 指向被冲销的物理记录；退款 `refund_of` 指向原支出 `logical_record_id`。逐次还原：同一 `logical_record_id` 内按 `operation_id` 分组，每组看本次的 `reversal` + `correction`（`created_at`、快照、`reversal_of`）。

### 5.2 账户余额

```
balance(account_id) =
  Σ record.amount WHERE to_account_id = :account_id
  − Σ record.amount WHERE from_account_id = :account_id
```
（`amount` 为带符号值；冲红行已为负）。`opening` 正值记在 `to_account_id`，负余额（信用卡欠款）记在 `from_account_id`，由上式统一推导。

### 5.3 资产剩余笔数

```
remaining_units(asset_id) =
  asset.total_units
  − Σ record.units
    WHERE asset_id = :asset_id
      AND business_type = 'transfer'
      AND transfer_kind = 'asset_account'
```
（提取调拨 `units` 为正，冲红行 `units` 为负；买入的 `account_asset` 不计入扣减。）

### 5.4 负债剩余本金

```
principal_eff(r) = COALESCE(r.principal_amount, r.amount - COALESCE(r.interest_amount, 0))
remaining_principal(liability_id) =
  Σ r.amount       WHERE r.liability_id=? AND r.business_type='opening' AND r.opening_kind='liability'
  + Σ r.amount     WHERE r.liability_id=? AND r.business_type='transfer' AND r.transfer_kind='external_in'
  − Σ principal_eff(r) WHERE r.liability_id=? AND r.business_type='expense'
```
- 每项包含全部记录（含冲红负额）。
- `liability.initial_principal` 是登记本金：存量贷款（`opening`）同事务写 `opening_kind=liability` 流水；新借入（`borrow`）同事务写 `transfer(external_in)` 流水；两者金额须等于它；审计校验 `initial_principal = Σ opening(liability) + Σ external_in`。**投影只以上式链上记录为准**。

### 5.5 收支净额与预算实际、投资亏损

对任意分组 G（全局，或按类别/归属人/标签/账户/资产/月份筛选后的子集）：

```
支出净额(G) = Σ r.amount WHERE r.business_type='expense' 且 r in G
             − Σ r.amount WHERE r.business_type='refund'  且 r in G
收入(G)     = Σ r.amount WHERE r.business_type='income'  且 r in G
净额(G)     = 收入(G) − 支出净额(G)
```
- 退款类别固定继承原单，归属人/标签/资产默认继承（可改），按对应维度筛选时留在同一组抵减。
- **预算实际**：按 `period_type/period_key` 取 `business_date` 所在周期，按类别分组代入上面的支出/收入净额（预算口径按 `amount` 全额，覆盖还本；即 `expense` 金额不换成利息）。预算父子独立、超限标色由应用投影。
- **其中：投资亏损**（D61）：
  ```
  investment_loss(G) = Σ r.amount WHERE r.business_type='expense' AND r.special_flag='investment_loss' 且 r in G
  ```
  已包含在支出净额里，单独列示/筛选，不改公式。

### 5.6 负债本息三口径

- 现金流（默认统计、预算）：`expense.amount`
- 损益（会计口径）：`COALESCE(interest_amount, 0)`（无负债关联时可空按 0）；可切换
- 净资产扣减：`principal_eff`（现值）与 §5.4 一致
- 还款三字段校验：`amount = principal + interest`（缺项按差额归一化，两项皆空则本金=amount、利息=0）；本金累计不得超过剩余本金。

---

## 6. 写入事务边界（应用层必须遵守）

| 操作 | 同事务内容 |
|---|---|
| 记一笔 | 读 `ledger` 链尾 → 算 hash → 插 `record(seq+1)` → 更新 `ledger.chain_head_*`；校验必填/金额/快照限长；若关联计划/退款还需校验累计限额等 |
| 修改（冲红+更正） | 插入 `reversal`（负金额，`reversal_of` 指原物理记录，`business_date` 继承原单，同 `logical_record_id`）+ `correction`（正金额，`business_date` 默认继承原单，显式改日期才用新日期），两条同新 `operation_id`，同事务追加两笔并更新链尾；原单不改 |
| 删除 | 仅插入一条 `reversal`（负金额），同事务追加并更新链尾 |
| 退款 | 插 `refund`（`refund_of` 指向原支出逻辑单、类别继承、累计有效退款 ≤ 原单净额）；校验原单未被删除/金额未被改低于累计退款 |
| 资产提取 | 同事务追加**两笔**：`transfer(asset_account)`（金额=提取成本）+ 差额 `income`/`expense`（到账−成本，同 `business_date`、同 `operation_id`、同 `asset_id`、各自 `logical_record_id`）；差额<0 时该 expense 带 `special_flag=investment_loss` |
| 待办确认 | `pending` 标 confirmed 并写 `record_id`/`logical_record_id`；插入正式 record（携带 `period_no`/`occurrence_no` 快照）；同系列生成下一条 pending（按 `(plan_id, 目标期号)` 或 `(plan_id, 目标序号)` 查 `plan_preset` 覆盖，无预设整笔继承上一笔）；`plan.period_no`/`plan.occurrence_no` 推进到下一期目标；全在同一事务 |
| 跳过/删除待办 | `pending.status='skipped'`（或软删）；不生成流水；同事务推进 `plan.period_no`（有期号）/`occurrence_no` 并立即生成下一条 pending（无 `plan_preset` 时继承上一笔） |
| 计划暂停/恢复 | 只改 `plan.status/paused_at` 与待办 `status=frozen`/恢复及日期顺延；不写 `ledger_event`、不入链 |
| 建账 | 插 `ledger` → 插 owner `ledger_member`（role_code=`maintainer`）→ 回填 `ledger.owner_member_id` → 从 `ledger_role_template`/`ledger_role_template_permission` 整份拷贝 `ledger_role` + `ledger_role_permission`；写 `ledger_event`（owner 加入）；全同一事务 |
| 删除账户 | 先校验链投影余额=0，再将 `account.status='deleted'`、`deleted_seq>0`；删除不改已有流水 |
| 配置变更 | 仅写 `ledger_event`（before/after）；计划层/预算不写事件；平台管理员操作（角色/模板/配置/邀请/用户禁用）写 `sys_admin_log`；账本角色权限格修改写 `ledger_event` |
| 账单导入提交 | 全批一个事务：逐行按目标账本校验 → `RecordSupport.append` 追加 `normal` 流水（每目标账本共用一个新 `operation_id`，退款延后到第二遍）→ 写 `import_batch` 与 `import_item`（已有 skip 行原地更新）→ `remember` 规则 lenient 保存；任一行失败整批回滚（错误文案带「第 N 行：」）；不改动任何既有流水 |

**权限判定（应用层 `AccessPolicy`）**：
1. 平台接口：`is_super=1` → 放行；否则 `sys_role_permission` 命中 `scope='system'` 的 perm_code → 放行；否则拒绝（统一 401/403，不复用账本的权限错误码）。
2. 账本接口：成员必须 `status='active' AND deleted_seq=0`；`ledger.owner_member_id == member.id` → 放行；否则 `ledger_role_permission(ledger_id, member.role_code, perm_code).allow=1` → 放行；否则拒绝。
3. 账本角色权限矩阵修改：仅 owner（`role.permission.write` 不进行列）；只能改 `SWITCHABLE_LEDGER_PERMS` 且不能给 `auditor` 授写权限；变更写 `ledger_event`。

**并发与一致性**：SQLite 单写者；所有写操作 `BEGIN IMMEDIATE`；`record` 追加与 `ledger.chain_head_*` 更新必须同一事务；`record`/`ledger_event` 的 UPDATE/DELETE 触发器拒绝修改。账本归档后应用层拒写（`status='archived'`）。

---


## 7. 预留字段与设计取舍（评审点）

1. **`split_group` / `attachment_hash`**：只建列、进 hash、V1 恒 `NULL`，不加功能；将来附件上传/一录多笔不破坏链结构。
2. **期号口径已改回：当前期号存 `plan.period_no`，不存"下期期号"**：需求 §7.5 的 `current_period` 与 `period_no` 语义重合，只保留 `plan.period_no` 一列（当前期号/本期待办期号，有期号系列非空；可手动校正；推进 +1）。下一期不在表里，确认/跳过事务里 `+1` 算出写入新 `pending.period_no` 并回写 `plan.period_no`。`plan_preset` 不再用字符串 `period_key`，改为显式 `(plan_id, period_no)`（有期号系列）或 `(plan_id, occurrence_no)`（无期号系列）唯一，值域与 `plan.period_no`/`plan.occurrence_no` 相同；预设可提前维护未来任意期，不与当前期号建外键。
3. **`record` 不存整份 `content_json`**：避免“列值改了但 JSON 没改”的双写风险；hash 验证直接按固定字段顺序从列值规范序列化。
4. **`from_account` / `to_account` 方向约定**：全部用方向列而非负金额（除冲红），使账户余额、资产/负债投影都可用统一带符号求和，不需按类型写分支。
5. **`ledger.chain_head_*`**：链尾只存最新 seq/hash；`seq` 由账本行事务保护，避免并发取到相同 `seq`（SQLite 单写者够用；多实例另议）。
6. **`plan`/`plan_preset`/`pending`/`budget` 不写 `ledger_event`**：已按 D23/D50 收严；审计页只展示配置层事件 + 冲红链 + 链校验。
7. **`liability.initial_principal` 与链上流水**：`initial_principal` 为登记/展示值，剩余本金以链上记录为准；存量贷款写 `opening(liability)`、新借入写 `transfer(external_in)`，同事务写入且金额一致，审计校验 `initial_principal = Σ opening + Σ external_in`；避免重复累加。
8. **`account.opening` 唯一性**：每账户最多一笔有效 opening 由应用事务校验（含冲红重记场景；SQLite 部分唯一索引无法覆盖冲红后重记，故不上 DB 层硬唯一）。
9. **索引策略**：以 `ledger_id` 前缀覆盖筛选；查询目标压测数据量 3.65 万～11 万行，SQLite 索引足够；预聚合/`account_balance_cache` 后置可选。
10. **权限两维度（本轮照 daily 做全）**：系统维度 `sys_user`+RBAC 五表（`sys_role` / `sys_permission` / `sys_user_role` / `sys_role_permission` / `sys_user_capability`）+ `system_config` + `sys_admin_log`；账本维度 `ledger_role_template(+permission)` 模板层 + `ledger_role(+permission)` 每账本快照 + `ledger_member`（`role_code` 档位）+ `ledger_invite`。创建者用 `ledger.owner_member_id` 唯一事实来源，不再用 `member.role='creator'` 和 `permission_grant`；配置授权改为 owner 改 `ledger_role_permission` 的 `allow`（可开关白名单 8 项）。

> 已落为迁移：`V1__init.sql`（35 张表 / 69 个索引 / 6 个 append-only 触发器）+ `V2__seed_rbac.sql`（种子）；已通过 Spring Boot 测试的 Flyway 实跑校验。下一步：领域模型与接口契约（`docs/api/`）。
>
> 落表时修正一处 DDL 漏洞：SQLite 的 CHECK 对 `NULL` 结果视为通过，原 `transfer_kind IN (...)` / `opening_kind IN (...)` / `plan_direction IN (...)` 在列为 NULL 时会放行；迁移与 §3.2 均已补 `IS NOT NULL` 前置条件。
