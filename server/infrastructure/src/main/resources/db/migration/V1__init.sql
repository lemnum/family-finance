-- ============================================================================
-- 家庭记账 · V1 初始化表结构（SQLite）
-- 依据：docs/db/schema.md（逐表对应；字段 / CHECK / 索引 / 触发器 / append-only 均按该文档）
-- 约定（schema.md §1）：
--   * 主键 TEXT（应用层 ULID）；金额 INTEGER 分；业务日期 TEXT 'YYYY-MM-DD'；
--     时间戳 INTEGER UTC 毫秒；布尔 INTEGER 0/1；枚举 TEXT + CHECK。
--   * 只做逻辑外键（应用层校验），不建物理 FOREIGN KEY。
--   * deleted_seq：0=有效，删除写删除时刻毫秒（>0）。
--   * record / ledger_event / sys_admin_log 为 append-only，加触发器拒 UPDATE/DELETE。
--   * account_balance_cache 为可选投影缓存（V1 可不建），本迁移不建。
-- 种子数据在 V2__seed_rbac.sql。
-- ============================================================================

-- ============================================================================
-- 1. 平台账号与系统维度 RBAC
-- ============================================================================

CREATE TABLE sys_user (
  id                     TEXT PRIMARY KEY,
  username               TEXT NOT NULL,
  nickname               TEXT NOT NULL DEFAULT '',
  status                 TEXT NOT NULL DEFAULT 'pending' CHECK (status IN ('pending','active','disabled')),
  register_source        TEXT NOT NULL DEFAULT 'self' CHECK (register_source IN ('self','admin','invite')),
  register_scene         TEXT,
  username_change_count  INTEGER NOT NULL DEFAULT 0,
  disabled_at            INTEGER,
  token_version          INTEGER NOT NULL DEFAULT 0,
  registered_at          INTEGER NOT NULL,
  activated_at           INTEGER,
  last_login_at          INTEGER,
  deleted_seq            INTEGER NOT NULL DEFAULT 0,
  deleted_at             INTEGER,
  deleted_by_user_id     TEXT
);
CREATE UNIQUE INDEX ux_sys_user_username ON sys_user(username, deleted_seq);
CREATE INDEX ix_sys_user_status ON sys_user(status, registered_at DESC) WHERE deleted_seq = 0;
CREATE INDEX ix_sys_user_disabled ON sys_user(disabled_at) WHERE disabled_at IS NOT NULL AND deleted_seq = 0;

CREATE TABLE sys_user_identity (
  id            TEXT PRIMARY KEY,
  user_id       TEXT NOT NULL,
  provider      TEXT NOT NULL CHECK (provider IN ('miniapp','wechat_union','phone','email','password')),
  identifier    TEXT NOT NULL CHECK (identifier <> ''),
  credential    TEXT,                        -- password: 'pbkdf2$210000$<salt hex>$<hash hex>'；其余凭证为 NULL
  allow_login   INTEGER NOT NULL DEFAULT 1 CHECK (allow_login IN (0,1)),
  verified      INTEGER NOT NULL DEFAULT 0 CHECK (verified IN (0,1)),
  verified_at   INTEGER,
  last_login_at INTEGER,
  created_at    INTEGER NOT NULL,
  deleted_seq   INTEGER NOT NULL DEFAULT 0,
  deleted_at    INTEGER,
  CHECK (provider <> 'password' OR (identifier = user_id AND credential IS NOT NULL))
);
CREATE UNIQUE INDEX ux_identity_provider_identifier ON sys_user_identity(provider, identifier, deleted_seq);
CREATE INDEX ix_identity_user ON sys_user_identity(user_id, provider, deleted_seq);
CREATE UNIQUE INDEX ux_identity_phone ON sys_user_identity(user_id)
  WHERE provider = 'phone' AND allow_login = 1 AND deleted_seq = 0;

CREATE TABLE sys_role (
  id           TEXT PRIMARY KEY,
  role_code    TEXT NOT NULL,
  role_name    TEXT NOT NULL,
  is_system    INTEGER NOT NULL DEFAULT 0 CHECK (is_system IN (0,1)),
  is_super     INTEGER NOT NULL DEFAULT 0 CHECK (is_super IN (0,1)),
  remark       TEXT,
  created_at   INTEGER NOT NULL,
  deleted_seq  INTEGER NOT NULL DEFAULT 0,
  deleted_at   INTEGER
);
CREATE UNIQUE INDEX ux_sys_role_code ON sys_role(role_code, deleted_seq);

CREATE TABLE sys_permission (
  id            TEXT PRIMARY KEY,
  perm_code     TEXT NOT NULL,
  perm_name     TEXT NOT NULL,
  scope         TEXT NOT NULL CHECK (scope IN ('system','ledger')),
  perm_group    TEXT NOT NULL,
  is_sensitive  INTEGER NOT NULL DEFAULT 0 CHECK (is_sensitive IN (0,1)),
  sort_no       INTEGER NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_sys_permission_code ON sys_permission(perm_code);
CREATE INDEX ix_sys_permission_scope ON sys_permission(scope, perm_group, sort_no);

CREATE TABLE sys_user_role (
  id                  TEXT PRIMARY KEY,
  user_id             TEXT NOT NULL,
  role_id             TEXT NOT NULL,
  granted_by_user_id  TEXT,
  granted_at          INTEGER NOT NULL,
  deleted_seq         INTEGER NOT NULL DEFAULT 0,
  deleted_at          INTEGER
);
CREATE UNIQUE INDEX ux_sys_user_role ON sys_user_role(user_id, role_id, deleted_seq);
CREATE INDEX ix_sys_user_role_role ON sys_user_role(role_id, deleted_seq);

CREATE TABLE sys_role_permission (
  id           TEXT PRIMARY KEY,
  role_id      TEXT NOT NULL,
  perm_id      TEXT NOT NULL,
  deleted_seq  INTEGER NOT NULL DEFAULT 0,
  deleted_at   INTEGER
);
CREATE UNIQUE INDEX ux_sys_role_permission ON sys_role_permission(role_id, perm_id, deleted_seq);

CREATE TABLE sys_user_capability (
  id                  TEXT PRIMARY KEY,
  user_id             TEXT NOT NULL,
  cap_code            TEXT NOT NULL,
  cap_value           INTEGER NOT NULL,
  updated_by_user_id  TEXT,
  updated_at          INTEGER NOT NULL
);
CREATE UNIQUE INDEX ux_sys_user_capability ON sys_user_capability(user_id, cap_code);

CREATE TABLE system_config (
  config_key          TEXT PRIMARY KEY,
  config_value        TEXT NOT NULL,
  value_type          TEXT NOT NULL DEFAULT 'string' CHECK (value_type IN ('string','int','bool')),
  remark              TEXT,
  updated_by_user_id  TEXT,
  updated_at          INTEGER NOT NULL
);

CREATE TABLE sys_admin_log (
  id                TEXT PRIMARY KEY,
  operator_user_id  TEXT NOT NULL,
  target_type       TEXT NOT NULL,
  target_id         TEXT,
  action            TEXT NOT NULL,
  before_json       TEXT,
  after_json        TEXT,
  request_id        TEXT,
  created_at        INTEGER NOT NULL
);
CREATE INDEX ix_sys_admin_log_time ON sys_admin_log(created_at DESC);
CREATE INDEX ix_sys_admin_log_target ON sys_admin_log(target_type, target_id);
CREATE TRIGGER trg_sys_admin_log_no_update BEFORE UPDATE ON sys_admin_log
BEGIN SELECT RAISE(ABORT, 'sys_admin_log is append-only'); END;
CREATE TRIGGER trg_sys_admin_log_no_delete BEFORE DELETE ON sys_admin_log
BEGIN SELECT RAISE(ABORT, 'sys_admin_log is append-only'); END;

CREATE TABLE user_pref (
  user_id                     TEXT PRIMARY KEY,
  open_reversal_chain_on_tap  INTEGER NOT NULL DEFAULT 0 CHECK (open_reversal_chain_on_tap IN (0,1)),
  updated_at                  INTEGER NOT NULL
);

CREATE TABLE registration_invite (
  id                  TEXT PRIMARY KEY,
  code                TEXT NOT NULL,
  channel             TEXT NOT NULL CHECK (channel IN ('code','phone')),
  target_value        TEXT,
  max_uses            INTEGER NOT NULL DEFAULT 1,
  used_count          INTEGER NOT NULL DEFAULT 0,
  status              TEXT NOT NULL DEFAULT 'pending' CHECK (status IN ('pending','revoked')),
  expire_at           INTEGER NOT NULL,
  created_by_user_id  TEXT NOT NULL,
  created_at          INTEGER NOT NULL,
  deleted_seq         INTEGER NOT NULL DEFAULT 0,
  deleted_at          INTEGER,
  CHECK ((channel = 'code'  AND target_value IS NULL)
      OR (channel = 'phone' AND target_value IS NOT NULL AND target_value <> ''))
);
CREATE UNIQUE INDEX ux_reg_invite_code ON registration_invite(code, deleted_seq);
CREATE INDEX ix_reg_invite_status ON registration_invite(status, expire_at) WHERE deleted_seq = 0;
CREATE INDEX ix_reg_invite_target ON registration_invite(channel, target_value) WHERE target_value IS NOT NULL;

CREATE TABLE registration_invite_use (
  id         TEXT PRIMARY KEY,
  invite_id  TEXT NOT NULL,
  user_id    TEXT NOT NULL,
  used_at    INTEGER NOT NULL
);
CREATE UNIQUE INDEX ux_reg_invite_use ON registration_invite_use(invite_id, user_id);

CREATE TABLE login_session (
  id           TEXT PRIMARY KEY,
  ticket       TEXT NOT NULL,
  appid        TEXT NOT NULL,
  openid       TEXT NOT NULL,
  unionid      TEXT,
  phone        TEXT,
  user_id      TEXT,
  stage        TEXT NOT NULL DEFAULT 'created' CHECK (stage IN ('created','sms_sent','done')),
  created_at   INTEGER NOT NULL,
  expire_at    INTEGER NOT NULL,
  consumed_at  INTEGER
);
CREATE UNIQUE INDEX ux_login_session_ticket ON login_session(ticket);
CREATE INDEX ix_login_session_expire ON login_session(expire_at);

CREATE TABLE sms_code (
  id                 TEXT PRIMARY KEY,
  phone              TEXT NOT NULL,
  scene              TEXT NOT NULL CHECK (scene IN ('login','bind')),
  code_hash          TEXT NOT NULL,
  ticket             TEXT,
  expire_at          INTEGER NOT NULL,
  verify_fail_count  INTEGER NOT NULL DEFAULT 0,
  used_at            INTEGER,
  request_ip         TEXT,
  created_at         INTEGER NOT NULL
);
CREATE INDEX ix_sms_code_phone ON sms_code(phone, scene, created_at DESC);
CREATE INDEX ix_sms_code_expire ON sms_code(expire_at);

CREATE TABLE sms_send_log (
  id              TEXT PRIMARY KEY,
  phone           TEXT NOT NULL,
  scene           TEXT NOT NULL,
  provider        TEXT NOT NULL DEFAULT 'tencent',
  result          TEXT NOT NULL CHECK (result IN ('ok','fail')),
  provider_msg_id TEXT,
  error_code      TEXT,
  request_ip      TEXT,
  created_at      INTEGER NOT NULL
);
CREATE INDEX ix_sms_send_log_phone ON sms_send_log(phone, created_at DESC);
CREATE INDEX ix_sms_send_log_ip ON sms_send_log(request_ip, created_at DESC);
CREATE INDEX ix_sms_send_log_time ON sms_send_log(created_at);


-- ============================================================================
-- 2. 账本与账本维度角色权限
-- ============================================================================

CREATE TABLE ledger (
  id                   TEXT PRIMARY KEY,
  name                 TEXT NOT NULL,
  currency             TEXT NOT NULL DEFAULT 'CNY',
  status               TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active','archived')),
  chain_head_seq       INTEGER NOT NULL DEFAULT 0,
  chain_head_hash      TEXT NOT NULL,
  created_by_user_id   TEXT NOT NULL,
  owner_member_id      TEXT,
  archived_at          INTEGER,
  archived_by_user_id  TEXT,
  created_at           INTEGER NOT NULL,
  updated_at           INTEGER NOT NULL
);
CREATE UNIQUE INDEX ux_ledger_owner ON ledger(owner_member_id) WHERE owner_member_id IS NOT NULL;

-- 模板层（平台管理员维护；建账时整份拷贝到 ledger_role / ledger_role_permission，不回落）
CREATE TABLE ledger_role_template (
  id                  TEXT PRIMARY KEY,
  role_code           TEXT NOT NULL,
  role_name           TEXT NOT NULL,
  is_builtin          INTEGER NOT NULL DEFAULT 1 CHECK (is_builtin IN (0,1)),
  sort_order          INTEGER NOT NULL DEFAULT 0,
  updated_at          INTEGER NOT NULL,
  updated_by_user_id  TEXT
);
CREATE UNIQUE INDEX ux_ledger_role_template_code ON ledger_role_template(role_code);

CREATE TABLE ledger_role_template_permission (
  id                  TEXT PRIMARY KEY,
  role_code           TEXT NOT NULL,
  perm_code           TEXT NOT NULL,
  allow               INTEGER NOT NULL CHECK (allow IN (0,1)),
  updated_by_user_id  TEXT,
  updated_at          INTEGER NOT NULL
);
CREATE UNIQUE INDEX ux_ledger_role_template_perm ON ledger_role_template_permission(role_code, perm_code);

-- 实例层（每账本快照）
CREATE TABLE ledger_role (
  id                  TEXT PRIMARY KEY,
  ledger_id           TEXT NOT NULL,
  role_code           TEXT NOT NULL,
  role_name           TEXT NOT NULL,
  is_builtin          INTEGER NOT NULL DEFAULT 0 CHECK (is_builtin IN (0,1)),
  sort_order          INTEGER NOT NULL DEFAULT 0,
  updated_at          INTEGER NOT NULL,
  updated_by_user_id  TEXT
);
CREATE UNIQUE INDEX ux_ledger_role ON ledger_role(ledger_id, role_code);

CREATE TABLE ledger_role_permission (
  id                  TEXT PRIMARY KEY,
  ledger_id           TEXT NOT NULL,
  role_code           TEXT NOT NULL,
  perm_code           TEXT NOT NULL,
  allow               INTEGER NOT NULL CHECK (allow IN (0,1)),
  updated_by_user_id  TEXT,
  updated_at          INTEGER NOT NULL
);
CREATE UNIQUE INDEX ux_ledger_role_permission ON ledger_role_permission(ledger_id, role_code, perm_code);

CREATE TABLE ledger_member (
  id                   TEXT PRIMARY KEY,
  ledger_id            TEXT NOT NULL,
  user_id              TEXT NOT NULL,
  role_code            TEXT NOT NULL,
  status               TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active','removed')),
  joined_at            INTEGER NOT NULL,
  removed_at           INTEGER,
  removed_by_user_id   TEXT,
  invited_by_user_id   TEXT,
  invite_id            TEXT,
  remark               TEXT,
  created_at           INTEGER NOT NULL,
  updated_at           INTEGER NOT NULL,
  deleted_seq          INTEGER NOT NULL DEFAULT 0,
  deleted_at           INTEGER
);
CREATE UNIQUE INDEX ux_ledger_member ON ledger_member(ledger_id, user_id, deleted_seq);
CREATE INDEX ix_ledger_member_user ON ledger_member(user_id, status, deleted_seq);
CREATE INDEX ix_ledger_member_role ON ledger_member(ledger_id, role_code);

CREATE TABLE ledger_invite (
  id                 TEXT PRIMARY KEY,
  ledger_id          TEXT NOT NULL,
  invitee_type       TEXT NOT NULL CHECK (invitee_type IN ('phone','username')),
  invitee_value      TEXT NOT NULL,
  invitee_user_id    TEXT,
  preset_role_code   TEXT NOT NULL,
  status             TEXT NOT NULL DEFAULT 'pending' CHECK (status IN ('pending','accepted','expired','revoked')),
  expire_at          INTEGER NOT NULL,
  created_by_user_id TEXT NOT NULL,
  created_at         INTEGER NOT NULL,
  accepted_at        INTEGER,
  accepted_member_id TEXT,
  deleted_seq        INTEGER NOT NULL DEFAULT 0,
  deleted_at         INTEGER
);
CREATE UNIQUE INDEX ux_ledger_invite_pending ON ledger_invite(ledger_id, invitee_type, invitee_value)
  WHERE status = 'pending' AND deleted_seq = 0;
CREATE INDEX ix_ledger_invite_user ON ledger_invite(invitee_user_id, status);
CREATE INDEX ix_ledger_invite_value ON ledger_invite(invitee_value, status);
CREATE INDEX ix_ledger_invite_expire ON ledger_invite(expire_at) WHERE status = 'pending';


-- ============================================================================
-- 3. 配置事件、checkpoint、主数据（account / asset / liability / category / tag）
-- ============================================================================

CREATE TABLE ledger_event (
  id                   TEXT PRIMARY KEY,
  ledger_id            TEXT NOT NULL,
  actor_user_id        TEXT NOT NULL,
  actor_name_snapshot  TEXT NOT NULL,
  action               TEXT NOT NULL,
  target_type          TEXT NOT NULL,
  target_id            TEXT,
  before_json          TEXT,
  after_json           TEXT,
  created_at           INTEGER NOT NULL
);
CREATE INDEX ix_ledger_event_time ON ledger_event(ledger_id, created_at, id);
CREATE INDEX ix_ledger_event_target ON ledger_event(ledger_id, target_type, target_id);
-- append-only：禁止 UPDATE / DELETE
CREATE TRIGGER trg_ledger_event_no_update BEFORE UPDATE ON ledger_event
BEGIN SELECT RAISE(ABORT, 'ledger_event is append-only'); END;
CREATE TRIGGER trg_ledger_event_no_delete BEFORE DELETE ON ledger_event
BEGIN SELECT RAISE(ABORT, 'ledger_event is append-only'); END;

CREATE TABLE checkpoint (
  id               TEXT PRIMARY KEY,
  ledger_id        TEXT NOT NULL,
  seq              INTEGER NOT NULL,
  chain_hash       TEXT NOT NULL,
  balances_json    TEXT NOT NULL,
  aggregates_json  TEXT NOT NULL,
  created_at       INTEGER NOT NULL
);
CREATE UNIQUE INDEX ux_checkpoint_ledger_seq ON checkpoint(ledger_id, seq);

CREATE TABLE account (
  id                  TEXT PRIMARY KEY,
  ledger_id           TEXT NOT NULL,
  name                TEXT NOT NULL,
  type                TEXT NOT NULL CHECK (type IN ('bank','credit_card','cash','third_party','other')),
  tail_no             TEXT,
  currency            TEXT NOT NULL DEFAULT 'CNY',
  credit_limit        INTEGER,
  status              TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled','deleted')),
  remark              TEXT,
  created_by_user_id  TEXT NOT NULL,
  created_at          INTEGER NOT NULL,
  updated_at          INTEGER NOT NULL,
  deleted_seq         INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX ix_account_ledger ON account(ledger_id, deleted_seq, status);

CREATE TABLE asset (
  id                      TEXT PRIMARY KEY,
  ledger_id               TEXT NOT NULL,
  name                    TEXT NOT NULL,
  asset_type              TEXT NOT NULL CHECK (asset_type IN ('wealth','stock','bond','property','other')),
  code                    TEXT,
  cost_amount             INTEGER NOT NULL CHECK (cost_amount >= 0),
  total_units             INTEGER NOT NULL CHECK (total_units > 0),
  unit_label              TEXT NOT NULL DEFAULT '份',
  start_date              TEXT,
  end_date                TEXT,
  expected_return         INTEGER,
  meta_json               TEXT NOT NULL DEFAULT '{}',
  status                  TEXT NOT NULL DEFAULT 'holding' CHECK (status IN ('holding','matured','sold','disposed')),
  account_id              TEXT,
  exclude_from_net_worth  INTEGER NOT NULL DEFAULT 0 CHECK (exclude_from_net_worth IN (0,1)),
  remark                  TEXT,
  created_by_user_id      TEXT NOT NULL,
  created_at              INTEGER NOT NULL,
  updated_at              INTEGER NOT NULL,
  deleted_seq             INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX ix_asset_ledger ON asset(ledger_id, deleted_seq, status);
CREATE INDEX ix_asset_type ON asset(ledger_id, asset_type);

CREATE TABLE liability (
  id                 TEXT PRIMARY KEY,
  ledger_id          TEXT NOT NULL,
  name               TEXT NOT NULL,
  liability_type     TEXT NOT NULL CHECK (liability_type IN ('mortgage','car_loan','credit_loan','other')),
  initial_principal  INTEGER NOT NULL CHECK (initial_principal >= 0),
  account_id         TEXT,
  owner_user_id      TEXT,
  start_date         TEXT,
  end_date           TEXT,
  status             TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active','settled')),
  remark             TEXT,
  created_by_user_id TEXT NOT NULL,
  created_at         INTEGER NOT NULL,
  updated_at         INTEGER NOT NULL,
  deleted_seq        INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX ix_liability_ledger ON liability(ledger_id, deleted_seq, status);

CREATE TABLE category (
  id           TEXT PRIMARY KEY,
  ledger_id    TEXT NOT NULL,
  direction    TEXT NOT NULL CHECK (direction IN ('income','expense')),
  parent_id    TEXT,
  name         TEXT NOT NULL,
  color        TEXT,
  sort_order   INTEGER NOT NULL DEFAULT 0,
  status       TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled')),
  created_at   INTEGER NOT NULL,
  updated_at   INTEGER NOT NULL,
  deleted_seq  INTEGER NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_category_name ON category(ledger_id, direction, IFNULL(parent_id, ''), name)
  WHERE deleted_seq = 0;
CREATE INDEX ix_category_tree ON category(ledger_id, direction, parent_id, sort_order);

CREATE TABLE category_template (
  id             TEXT PRIMARY KEY,
  template_key   TEXT NOT NULL,
  template_name  TEXT NOT NULL,
  parent_id      TEXT,
  direction      TEXT NOT NULL CHECK (direction IN ('income','expense')),
  name           TEXT NOT NULL,
  color          TEXT,
  sort_order     INTEGER NOT NULL DEFAULT 0,
  created_at     INTEGER NOT NULL,
  updated_at     INTEGER NOT NULL
);
CREATE INDEX ix_category_template ON category_template(template_key, direction, parent_id, sort_order);

CREATE TABLE tag (
  id           TEXT PRIMARY KEY,
  ledger_id    TEXT NOT NULL,
  name         TEXT NOT NULL,
  color        TEXT,
  created_at   INTEGER NOT NULL,
  updated_at   INTEGER NOT NULL,
  deleted_seq  INTEGER NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_tag_name ON tag(ledger_id, name) WHERE deleted_seq = 0;


-- ============================================================================
-- 4. 计划与预算（plan / plan_preset / pending / budget）
-- ============================================================================

CREATE TABLE plan (
  id                  TEXT PRIMARY KEY,
  ledger_id           TEXT NOT NULL,
  name                TEXT NOT NULL,
  direction           TEXT NOT NULL CHECK (direction IN ('income','expense')),
  period              TEXT NOT NULL CHECK (period IN ('month','quarter','year')),
  total_periods       INTEGER CHECK (total_periods IS NULL OR total_periods > 0),
  period_no           INTEGER CHECK (period_no IS NULL OR period_no > 0),
  occurrence_no       INTEGER NOT NULL DEFAULT 1 CHECK (occurrence_no > 0),
  status              TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active','paused','ended')),
  paused_at           INTEGER,
  remind_enabled      INTEGER NOT NULL DEFAULT 1 CHECK (remind_enabled IN (0,1)),
  created_by_user_id  TEXT NOT NULL,
  created_at          INTEGER NOT NULL,
  updated_at          INTEGER NOT NULL,
  deleted_seq         INTEGER NOT NULL DEFAULT 0,
  CHECK ((status = 'paused' AND paused_at IS NOT NULL) OR (status <> 'paused' AND paused_at IS NULL)),
  CHECK (total_periods IS NULL OR period_no IS NULL OR period_no <= total_periods)
);
CREATE INDEX ix_plan_ledger ON plan(ledger_id, deleted_seq, status);

CREATE TABLE plan_preset (
  id                TEXT PRIMARY KEY,
  ledger_id         TEXT NOT NULL,
  plan_id           TEXT NOT NULL,
  period_no         INTEGER CHECK (period_no IS NULL OR period_no > 0),
  occurrence_no     INTEGER CHECK (occurrence_no IS NULL OR occurrence_no > 0),
  amount            INTEGER CHECK (amount IS NULL OR amount <> 0),
  category_id       TEXT,
  account_id        TEXT,
  owner_user_id     TEXT,
  tag_ids_json      TEXT,
  remark            TEXT,
  liability_id      TEXT,
  principal_amount  INTEGER,
  interest_amount   INTEGER,
  cleared_fields    TEXT NOT NULL DEFAULT '[]',
  created_at        INTEGER NOT NULL,
  updated_at        INTEGER NOT NULL,
  deleted_seq       INTEGER NOT NULL DEFAULT 0,
  CHECK ((period_no IS NOT NULL AND occurrence_no IS NULL) OR (period_no IS NULL AND occurrence_no IS NOT NULL))
);
CREATE UNIQUE INDEX ux_plan_preset_period ON plan_preset(plan_id, period_no)
  WHERE period_no IS NOT NULL AND deleted_seq = 0;
CREATE UNIQUE INDEX ux_plan_preset_occ ON plan_preset(plan_id, occurrence_no)
  WHERE occurrence_no IS NOT NULL AND deleted_seq = 0;

CREATE TABLE pending (
  id                 TEXT PRIMARY KEY,
  ledger_id          TEXT NOT NULL,
  plan_id            TEXT NOT NULL,
  occurrence_no      INTEGER NOT NULL CHECK (occurrence_no > 0),
  period_no          INTEGER CHECK (period_no IS NULL OR period_no > 0),
  direction          TEXT NOT NULL CHECK (direction IN ('income','expense')),
  business_date      TEXT NOT NULL,
  amount             INTEGER NOT NULL CHECK (amount <> 0),
  category_id        TEXT,
  account_id         TEXT,
  owner_user_id      TEXT,
  tag_ids_json       TEXT NOT NULL DEFAULT '[]',
  remark             TEXT,
  liability_id       TEXT,
  principal_amount   INTEGER,
  interest_amount    INTEGER,
  status             TEXT NOT NULL DEFAULT 'pending' CHECK (status IN ('pending','frozen','confirmed','skipped')),
  record_id          TEXT,
  logical_record_id  TEXT,
  created_at         INTEGER NOT NULL,
  updated_at         INTEGER NOT NULL,
  deleted_seq        INTEGER NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_pending_plan_occ ON pending(plan_id, occurrence_no);
-- 每系列任一时刻最多一条活跃待办（pending/frozen）
CREATE UNIQUE INDEX ux_pending_active ON pending(plan_id)
  WHERE deleted_seq = 0 AND status IN ('pending','frozen');

CREATE TABLE budget (
  id                  TEXT PRIMARY KEY,
  ledger_id           TEXT NOT NULL,
  period_type         TEXT NOT NULL CHECK (period_type IN ('month','year')),
  period_key          TEXT NOT NULL,
  direction           TEXT NOT NULL CHECK (direction IN ('income','expense')),
  category_id         TEXT,
  amount              INTEGER NOT NULL CHECK (amount >= 0),
  created_by_user_id  TEXT NOT NULL,
  created_at          INTEGER NOT NULL,
  updated_at          INTEGER NOT NULL,
  deleted_seq         INTEGER NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_budget_key ON budget(ledger_id, period_type, period_key, direction, IFNULL(category_id, ''))
  WHERE deleted_seq = 0;


-- ============================================================================
-- 5. 核心事实表 record（流水 / hash 链；append-only）
--    字段顺序 = schema.md §3.1，也是 hash 的 content_json 序列化顺序
-- ============================================================================

CREATE TABLE record (
  id                            TEXT PRIMARY KEY,
  ledger_id                     TEXT NOT NULL,
  seq                           INTEGER NOT NULL,
  prev_hash                     TEXT NOT NULL,
  hash                          TEXT NOT NULL,
  business_type                 TEXT NOT NULL CHECK (business_type IN ('income','expense','refund','transfer','opening','adjustment')),
  record_role                   TEXT NOT NULL CHECK (record_role IN ('normal','reversal','correction')),
  logical_record_id             TEXT NOT NULL,
  operation_id                  TEXT NOT NULL,
  reversal_of                   TEXT,
  refund_of                     TEXT,
  actor_user_id                 TEXT NOT NULL,
  actor_name_snapshot           TEXT NOT NULL,
  owner_user_id                 TEXT,
  owner_name_snapshot           TEXT,
  category_id                   TEXT,
  category_name_snapshot        TEXT,
  category_path_snapshot        TEXT,
  tag_snapshots_json            TEXT NOT NULL DEFAULT '[]',
  from_account_id               TEXT,
  from_account_name_snapshot    TEXT,
  from_account_tail_snapshot    TEXT,
  to_account_id                 TEXT,
  to_account_name_snapshot      TEXT,
  to_account_tail_snapshot      TEXT,
  asset_id                      TEXT,
  asset_name_snapshot           TEXT,
  liability_id                  TEXT,
  liability_name_snapshot       TEXT,
  transfer_kind                 TEXT,
  opening_kind                  TEXT,
  amount                        INTEGER NOT NULL CHECK (amount <> 0),
  principal_amount              INTEGER,
  interest_amount               INTEGER,
  business_date                 TEXT NOT NULL,
  created_at                    INTEGER NOT NULL,
  remark_snapshot               TEXT,
  units                         INTEGER,
  plan_id                       TEXT,
  plan_direction                TEXT,
  occurrence_no                 INTEGER,
  period_no                     INTEGER,
  special_flag                  TEXT,
  split_group                   TEXT,
  attachment_hash               TEXT,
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

-- append-only：禁止 UPDATE / DELETE
CREATE TRIGGER trg_record_no_update BEFORE UPDATE ON record
BEGIN SELECT RAISE(ABORT, 'record is append-only'); END;
CREATE TRIGGER trg_record_no_delete BEFORE DELETE ON record
BEGIN SELECT RAISE(ABORT, 'record is append-only'); END;
