-- 映射规则作用域：支持「账本共享」（默认）与「仅自己」两种规则。
-- scope_user_id = '' 表示账本共享（所有成员可见、命中）；非空表示仅该用户可见、命中（须为账本成员）。
-- 唯一键带上 scope_user_id：同一 (rule_type, match_field, match_key) 可同时存在一条共享规则与每人各一条私有规则；
-- 命中时私有规则优先于共享规则。空串而非 NULL 是为了让唯一索引对共享规则同样生效（SQLite 唯一索引视为 NULL 互不相等）。
ALTER TABLE import_rule ADD COLUMN scope_user_id TEXT NOT NULL DEFAULT '';
DROP INDEX ux_import_rule;
CREATE UNIQUE INDEX ux_import_rule ON import_rule(ledger_id, scope_user_id, rule_type, match_field, match_key);
CREATE INDEX ix_import_rule_scope ON import_rule(ledger_id, scope_user_id);
