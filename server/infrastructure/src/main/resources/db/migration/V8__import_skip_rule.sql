-- 记账导入规则扩展：支持「支付方式 → 默认跳过」规则（rule_type='skip'）。
-- 说明：SQLite 无法修改已有 CHECK 约束，需重建 import_rule 表；数据原样拷贝，列与索引保持一致（V7 的 scope 机制不变）。
-- skip 规则：match_field 固定 pay_method，target_id 为 NULL（无目标对象）；命中行在预览时默认跳过、可改回入账。

CREATE TABLE import_rule_new (
    id                 TEXT PRIMARY KEY,
    ledger_id          TEXT NOT NULL,
    rule_type          TEXT NOT NULL CHECK (rule_type IN ('account','category','owner','skip')),
    match_field        TEXT NOT NULL CHECK (match_field IN ('pay_method','keyword')),
    match_key          TEXT NOT NULL,
    target_id          TEXT,
    created_by_user_id TEXT,
    created_at         INTEGER NOT NULL,
    updated_at         INTEGER NOT NULL,
    scope_user_id      TEXT NOT NULL DEFAULT '',
    CHECK (rule_type <> 'account' OR match_field = 'pay_method'),
    CHECK (rule_type <> 'category' OR match_field = 'keyword'),
    CHECK (rule_type <> 'skip' OR match_field = 'pay_method'),
    CHECK (rule_type = 'owner' OR rule_type = 'skip' OR target_id IS NOT NULL),
    CHECK (rule_type <> 'skip' OR target_id IS NULL)
);

INSERT INTO import_rule_new(id, ledger_id, rule_type, match_field, match_key, target_id,
                            created_by_user_id, created_at, updated_at, scope_user_id)
SELECT id, ledger_id, rule_type, match_field, match_key, target_id,
       created_by_user_id, created_at, updated_at, scope_user_id
FROM import_rule;

DROP TABLE import_rule;
ALTER TABLE import_rule_new RENAME TO import_rule;

CREATE UNIQUE INDEX ux_import_rule ON import_rule(ledger_id, scope_user_id, rule_type, match_field, match_key);
CREATE INDEX ix_import_rule_scope ON import_rule(ledger_id, scope_user_id);
