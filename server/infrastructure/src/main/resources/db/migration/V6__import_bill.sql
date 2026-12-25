-- 账单导入（微信 / 支付宝个人账单）：批次、行去重与追溯、映射记忆规则。
-- 说明：不动 record 表（record 的 hash 规范覆盖其全部列，新增列会破坏历史链校验），
--       来源追溯落在 import_item，按 record.logical_record_id 关联（逻辑单号终身稳定，跨冲红/更正不变）。

CREATE TABLE import_batch (
    id                  TEXT PRIMARY KEY,
    ledger_id           TEXT NOT NULL,
    source              TEXT NOT NULL CHECK (source IN ('wechat','alipay')),
    file_name           TEXT,
    period_start        TEXT,
    period_end          TEXT,
    total_rows          INTEGER NOT NULL DEFAULT 0,
    imported_rows       INTEGER NOT NULL DEFAULT 0,
    skipped_rows        INTEGER NOT NULL DEFAULT 0,
    duplicate_rows      INTEGER NOT NULL DEFAULT 0,
    actor_user_id       TEXT NOT NULL,
    actor_name_snapshot TEXT NOT NULL,
    created_at          INTEGER NOT NULL
);
CREATE INDEX ix_import_batch_ledger ON import_batch(ledger_id, created_at);

-- 每行账单的最终去向（入账后记录逻辑单号；跳过也留痕，下次导入同一段日期可识别「上次已忽略」）
CREATE TABLE import_item (
    id                TEXT PRIMARY KEY,
    batch_id          TEXT NOT NULL,
    ledger_id         TEXT NOT NULL,
    source            TEXT NOT NULL CHECK (source IN ('wechat','alipay')),
    external_key      TEXT NOT NULL,
    external_no       TEXT,
    action            TEXT NOT NULL CHECK (action IN ('expense','income','transfer','refund','skip')),
    record_logical_id TEXT,
    business_date     TEXT,
    amount            INTEGER,
    created_at        INTEGER NOT NULL,
    CHECK ((action = 'skip' AND record_logical_id IS NULL) OR (action <> 'skip' AND record_logical_id IS NOT NULL))
);
CREATE UNIQUE INDEX ux_import_item_key ON import_item(ledger_id, source, external_key);
CREATE INDEX ix_import_item_batch ON import_item(batch_id);
CREATE INDEX ix_import_item_no ON import_item(ledger_id, source, external_no);

-- 导入映射记忆（按账本）：支付方式→账户、关键词→类别、支付方式/关键词→归属人
CREATE TABLE import_rule (
    id                 TEXT PRIMARY KEY,
    ledger_id          TEXT NOT NULL,
    rule_type          TEXT NOT NULL CHECK (rule_type IN ('account','category','owner')),
    match_field        TEXT NOT NULL CHECK (match_field IN ('pay_method','keyword')),
    match_key          TEXT NOT NULL,
    target_id          TEXT,
    created_by_user_id TEXT,
    created_at         INTEGER NOT NULL,
    updated_at         INTEGER NOT NULL,
    CHECK (rule_type <> 'account' OR match_field = 'pay_method'),
    CHECK (rule_type <> 'category' OR match_field = 'keyword'),
    CHECK (rule_type = 'owner' OR target_id IS NOT NULL)
);
CREATE UNIQUE INDEX ux_import_rule ON import_rule(ledger_id, rule_type, match_field, match_key);
