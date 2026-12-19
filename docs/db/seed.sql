-- ============================================================================
-- 家庭记账 · 种子数据（系统维度 RBAC + 账本维度角色/权限模板 + 系统配置）
-- 依据：docs/db/schema.md §4.2（账本维度）、§4.13（系统维度）
-- 状态：设计稿（含自检 SQL、建账实例化与管理员自举说明）；INSERT 部分已落为
--       Flyway server/infrastructure/src/main/resources/db/migration/V2__seed_rbac.sql
--
-- 口径：
--   1. 纯 INSERT（不用 INSERT OR IGNORE）：写错或重复执行应直接报错。
--   2. 种子行主键用固定可读 ID（非 ULID）：字典/模板数据需被迁移、测试、联调稳定引用；
--      业务运行期新增行仍按通用约定用 ULID。
--   3. 时间列取迁移执行时刻：CAST(strftime('%s','now') AS INTEGER) * 1000（UTC 毫秒）。
--   4. 不含任何用户行 / openid / 手机号（真实凭据不入库）；首个管理员由应用启动自举，见文末 §7。
--   5. 5 个「仅 owner」账本权限点只进 sys_permission，不进模板/实例矩阵；
--      owner 判定走 ledger.owner_member_id（创建者短路），不查角色授权行。
--   6. 种子规模：sys_role 2、sys_permission 24（system 11 + ledger 13）、
--      sys_role_permission 12、ledger_role_template 2、ledger_role_template_permission 16、
--      system_config 8。
-- ============================================================================


-- ============================================================================
-- 1. 系统维度 RBAC
-- ============================================================================

-- 1.1 系统角色（结构支持任意新增角色；is_system=1 仅表示禁删/禁改权限集，不代表超管）
INSERT INTO sys_role (id, role_code, role_name, is_system, is_super, remark, created_at, deleted_seq, deleted_at) VALUES
 ('role_admin',  'ROLE_ADMIN',  '系统管理员', 1, 1, '超管（is_super 短路放行）；锁定：禁删、禁改权限集', CAST(strftime('%s','now') AS INTEGER) * 1000, 0, NULL),
 ('role_normal', 'ROLE_NORMAL', '普通用户',   1, 0, '默认角色：仅可创建账本；锁定：禁删、禁改权限集',   CAST(strftime('%s','now') AS INTEGER) * 1000, 0, NULL);

-- 1.2 权限字典 · 系统维度（scope='system'，共 11 个）
--     is_sensitive=1：涉及封禁/授权/开关/审计/模板等高风险项，管理端需二次确认。
INSERT INTO sys_permission (id, perm_code, perm_name, scope, perm_group, is_sensitive, sort_no) VALUES
 ('perm_sys_ledger_create',             'ledger.create',              '创建账本',             'system', 'ledger',      0,  10),
 ('perm_sys_user_view',                 'user.view',                  '查看用户',             'system', 'user',        0,  20),
 ('perm_sys_user_disable',              'user.disable',               '禁用/启用用户',        'system', 'user',        1,  30),
 ('perm_sys_user_role_assign',          'user.role.assign',           '分配系统角色',         'system', 'user',        1,  40),
 ('perm_sys_user_capability_override',  'user.capability.override',   '覆盖用户能力',         'system', 'user',        1,  50),
 ('perm_sys_invite_manage',             'invite.manage',              '注册邀请管理',         'system', 'invite',      1,  60),
 ('perm_sys_config_read',               'config.read',                '查看系统配置',         'system', 'config',      0,  70),
 ('perm_sys_config_registration_write', 'config.registration.write',  '注册开关与邀请参数',   'system', 'config',      1,  80),
 ('perm_sys_config_sms_write',          'config.sms.write',           '短信频控',             'system', 'config',      1,  90),
 ('perm_sys_admin_log_view',            'admin.log.view',             '查看系统审计日志',     'system', 'audit',       0, 100),
 ('perm_sys_ledger_role_template',      'ledger.role.template',       '账本角色模板维护',     'system', 'ledger_role', 1, 110);

-- 1.3 角色 → 系统权限（ROLE_ADMIN 全授 11 项；ROLE_NORMAL 仅 ledger.create）
--     is_super 会先短路放行，但授权行不能缺：缺了管理端权限矩阵会显示「没给」，且日后若调整
--     is_super 语义会静默失效（对齐 daily V15 的经验）。
INSERT INTO sys_role_permission (id, role_id, perm_id, deleted_seq, deleted_at) VALUES
 ('rp_admin_ledger_create',             'role_admin', 'perm_sys_ledger_create',             0, NULL),
 ('rp_admin_user_view',                 'role_admin', 'perm_sys_user_view',                 0, NULL),
 ('rp_admin_user_disable',              'role_admin', 'perm_sys_user_disable',              0, NULL),
 ('rp_admin_user_role_assign',          'role_admin', 'perm_sys_user_role_assign',          0, NULL),
 ('rp_admin_user_capability_override',  'role_admin', 'perm_sys_user_capability_override',  0, NULL),
 ('rp_admin_invite_manage',             'role_admin', 'perm_sys_invite_manage',             0, NULL),
 ('rp_admin_config_read',               'role_admin', 'perm_sys_config_read',               0, NULL),
 ('rp_admin_config_registration_write', 'role_admin', 'perm_sys_config_registration_write', 0, NULL),
 ('rp_admin_config_sms_write',          'role_admin', 'perm_sys_config_sms_write',          0, NULL),
 ('rp_admin_admin_log_view',            'role_admin', 'perm_sys_admin_log_view',            0, NULL),
 ('rp_admin_ledger_role_template',      'role_admin', 'perm_sys_ledger_role_template',      0, NULL),
 ('rp_normal_ledger_create',            'role_normal', 'perm_sys_ledger_create',            0, NULL);

-- 说明：
--   * 新用户首次激活时由应用写入 sys_user_role(user → role_normal)，不是种子（无用户行）。
--   * 注册邀请（registration_invite）兑换也只授 ROLE_NORMAL；管理员只能来自启动自举（§7）
--     或现有管理员执行 user.role.assign，不能由邀请产生。
--   * 日后新增系统权限点：必须同一迁移文件内同时补一条 ROLE_ADMIN 的 sys_role_permission，
--     否则管理端矩阵显示未授予（与 daily V15 同坑）。


-- ============================================================================
-- 2. 账本维度权限：权限字典（scope='ledger'，共 13 个）
--    可开关 8 项：record/plan/budget/asset/liability/tag/category/account.write
--    仅 owner 5 项：member.invite / member.remove / member.role.write /
--                  role.permission.write / ledger.settings.write
-- ============================================================================
INSERT INTO sys_permission (id, perm_code, perm_name, scope, perm_group, is_sensitive, sort_no) VALUES
 ('perm_ledger_record_write',         'record.write',           '记一笔/冲红更正/删除流水',        'ledger', 'record',    0,  10),
 ('perm_ledger_plan_write',           'plan.write',             '长期计划/预设/待办维护',          'ledger', 'plan',      0,  20),
 ('perm_ledger_budget_write',         'budget.write',           '预算维护',                        'ledger', 'budget',    0,  30),
 ('perm_ledger_asset_write',          'asset.write',            '资产记录与定义维护',              'ledger', 'asset',     0,  40),
 ('perm_ledger_liability_write',      'liability.write',        '负债借入/还款与定义维护',         'ledger', 'liability', 0,  50),
 ('perm_ledger_tag_write',            'tag.write',              '标签维护',                        'ledger', 'tag',       0,  60),
 ('perm_ledger_category_write',       'category.write',         '类别维护',                        'ledger', 'category',  0,  70),
 ('perm_ledger_account_write',        'account.write',          '账户维护',                        'ledger', 'account',   0,  80),
 ('perm_ledger_member_invite',        'member.invite',          '邀请成员（仅 owner）',            'ledger', 'member',    0,  90),
 ('perm_ledger_member_remove',        'member.remove',          '移除成员（仅 owner）',            'ledger', 'member',    0, 100),
 ('perm_ledger_member_role_write',    'member.role.write',      '调整成员角色（仅 owner）',        'ledger', 'member',    0, 110),
 ('perm_ledger_role_permission_write','role.permission.write',  '修改账本角色权限矩阵（仅 owner）', 'ledger', 'role',      0, 120),
 ('perm_ledger_ledger_settings_write','ledger.settings.write',  '账本设置：改名/归档（仅 owner）', 'ledger', 'ledger',    0, 130);

-- 注：scope='ledger' 时 is_sensitive 恒 0（该列只对 scope='system' 有意义）。


-- ============================================================================
-- 3. 账本维度角色模板（模板层；平台管理员经 ledger.role.template 维护）
--    建账时整份拷贝到 ledger_role / ledger_role_permission，之后账本内独立改、不回落模板。
-- ============================================================================

-- 3.1 模板角色（2 个，is_builtin=1）
INSERT INTO ledger_role_template (id, role_code, role_name, is_builtin, sort_order, updated_at, updated_by_user_id) VALUES
 ('lrt_maintainer', 'maintainer', '维护者', 1, 10, CAST(strftime('%s','now') AS INTEGER) * 1000, NULL),
 ('lrt_auditor',    'auditor',    '审计者', 1, 20, CAST(strftime('%s','now') AS INTEGER) * 1000, NULL);

-- 3.2 模板权限矩阵（2 角色 × 8 可开关项 = 16 行；审计者恒 0）
--     maintainer 默认：前 6 项 1；category.write / account.write 为 0
--     （由 owner 按需在账本内把这两格改成 1 来「配置授权」）。
INSERT INTO ledger_role_template_permission (id, role_code, perm_code, allow, updated_by_user_id, updated_at) VALUES
 ('lrtp_maintainer_record_write',    'maintainer', 'record.write',    1, NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('lrtp_maintainer_plan_write',      'maintainer', 'plan.write',      1, NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('lrtp_maintainer_budget_write',    'maintainer', 'budget.write',    1, NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('lrtp_maintainer_asset_write',     'maintainer', 'asset.write',     1, NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('lrtp_maintainer_liability_write', 'maintainer', 'liability.write', 1, NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('lrtp_maintainer_tag_write',       'maintainer', 'tag.write',       1, NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('lrtp_maintainer_category_write',  'maintainer', 'category.write',  0, NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('lrtp_maintainer_account_write',   'maintainer', 'account.write',   0, NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('lrtp_auditor_record_write',       'auditor',    'record.write',    0, NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('lrtp_auditor_plan_write',         'auditor',    'plan.write',      0, NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('lrtp_auditor_budget_write',       'auditor',    'budget.write',    0, NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('lrtp_auditor_asset_write',        'auditor',    'asset.write',     0, NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('lrtp_auditor_liability_write',    'auditor',    'liability.write', 0, NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('lrtp_auditor_tag_write',          'auditor',    'tag.write',       0, NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('lrtp_auditor_category_write',     'auditor',    'category.write',  0, NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('lrtp_auditor_account_write',      'auditor',    'account.write',   0, NULL, CAST(strftime('%s','now') AS INTEGER) * 1000);


-- ============================================================================
-- 4. 建账事务内实例化（每账本一次，由应用层执行；不是全局种子）
--    前置：同事务已插 ledger（owner_member_id 稍后回填）与 owner 的 ledger_member
--          （role_code='maintainer'，仅作档位；isOwner 由 ledger.owner_member_id 派生）。
--    示意 SQL：:role_row_ulid / :lrp_row_ulid 为「每行一个」应用生成的 ULID，
--    实际由 MyBatis 批量 foreach 执行（模板行数极小：2 行 / 16 行）。
-- ============================================================================

-- 4.1 角色：模板 2 行 → 本账本 2 行（role_name 拷贝后不随模板变）
-- INSERT INTO ledger_role (id, ledger_id, role_code, role_name, is_builtin, sort_order, updated_at, updated_by_user_id)
-- SELECT :role_row_ulid, :ledger_id, role_code, role_name, is_builtin, sort_order, :now, :owner_user_id
--   FROM ledger_role_template
--  ORDER BY sort_order;

-- 4.2 权限矩阵：模板 16 行 → 本账本 16 行（allow 原样拷贝；之后 owner 可改）
-- INSERT INTO ledger_role_permission (id, ledger_id, role_code, perm_code, allow, updated_by_user_id, updated_at)
-- SELECT :lrp_row_ulid, :ledger_id, role_code, perm_code, allow, NULL, :now
--   FROM ledger_role_template_permission;

-- 说明：
--   * 模板之后修改不追溯已建账本（老账本的角色/权限以自身 ledger_role* 行为准）。
--   * 账本内改单格：UPDATE ledger_role_permission SET allow=?, updated_by_user_id=?, updated_at=?
--     WHERE ledger_id=? AND role_code=? AND perm_code=?；同时写 ledger_event
--     （action='role.permission.write'，target_type='ledger_role_permission'）。
--     不允许 DELETE 行，只改 allow；auditor 的 allow 恒 0，应用禁止改 1。
--   * 建账事件：写 ledger_event（action='member.join' 或 'ledger.create'，按 §4.3 枚举）。


-- ============================================================================
-- 5. 系统配置默认值（8 个键）
-- ============================================================================
INSERT INTO system_config (config_key, config_value, value_type, remark, updated_by_user_id, updated_at) VALUES
 ('registration_open',           'false', 'bool',   '自助注册总开关（false=仅凭注册邀请码/手机号准入）', NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('registration_invite_channels','code',  'string', '允许的注册邀请通道，逗号分隔：code / code,phone',   NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('registration_invite_ttl_hours','24',   'int',    '注册邀请默认有效期（小时）',                         NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('registration_invite_max_uses','1',     'int',    '注册邀请默认可用次数',                               NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('sms_interval_seconds',        '60',    'int',    '同手机号短信最小间隔（秒）',                         NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('sms_daily_per_phone',         '5',     'int',    '同手机号 24h 短信上限',                              NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('sms_hourly_per_ip',           '10',    'int',    '同 IP 每小时短信上限',                               NULL, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('sms_daily_total_alert',       '500',   'int',    '全站日短信上限，达到触发告警',                       NULL, CAST(strftime('%s','now') AS INTEGER) * 1000);


-- ============================================================================
-- 6. 迁移后自检（期望值写在最后一列；任一行不符即迁移有缺陷）
-- ============================================================================
SELECT 'sys_role' AS item, COUNT(*) AS actual, 2 AS expected
  FROM sys_role WHERE deleted_seq = 0
UNION ALL
SELECT 'sys_permission.system', COUNT(*), 11
  FROM sys_permission WHERE scope = 'system'
UNION ALL
SELECT 'sys_permission.ledger', COUNT(*), 13
  FROM sys_permission WHERE scope = 'ledger'
UNION ALL
SELECT 'sys_role_permission', COUNT(*), 12
  FROM sys_role_permission WHERE deleted_seq = 0
UNION ALL
SELECT 'ledger_role_template', COUNT(*), 2
  FROM ledger_role_template
UNION ALL
SELECT 'ledger_role_template_permission', COUNT(*), 16
  FROM ledger_role_template_permission
UNION ALL
SELECT 'auditor_allow_nonzero(应=0)', COUNT(*), 0
  FROM ledger_role_template_permission WHERE role_code = 'auditor' AND allow = 1
UNION ALL
SELECT 'owner_only_perms_not_in_matrix(应=5)', COUNT(*), 5
  FROM sys_permission p
 WHERE p.scope = 'ledger'
   AND p.perm_code NOT IN (SELECT DISTINCT perm_code FROM ledger_role_template_permission)
UNION ALL
SELECT 'system_config', COUNT(*), 8
  FROM system_config;

-- 7. 管理员自举与下限（对齐 daily B15–B18 / K37–K40；由应用启动执行，不是迁移 SQL）
--    种子不含 sys_user / sys_user_identity / sys_user_role 行；首个 ROLE_ADMIN 由启动自举创建：
--      · 情况① 有持 ROLE_ADMIN 的用户但没有 provider='password' 凭证 → 补一个随机密码并打印控制台（升级路径）；
--      · 情况② 已有管理员且有密码 → 什么都不做（每次重启都打新密码 = 日志翻一遍就有一堆有效密码）；
--      · 情况③ 一个管理员都没有 → 同事务写入：
--          sys_user          : username='admin'（被占则 admin2…admin99）, status='active',
--                              register_source='admin'
--          sys_user_identity : provider='password', identifier=sys_user.id 的文本,
--                              credential='pbkdf2$210000$<salt hex>$<hash hex>',
--                              allow_login=1, verified=1
--          sys_user_role     : role_id='role_admin', granted_by_user_id=NULL（系统自举，记 sys_admin_log）
--        随机密码：16 位，字符集 ABCDEFGHJKMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789
--                  （去 0O1ILl，便于从日志手抄），只在控制台日志打印一次。
--
--    密码登录 POST /api/auth/login/password：所有失败统一同一错误码/文案；用户名不存在时也跑一次哈希
--    （防时序枚举）；账号状态在密码校验之后判；只限速不锁账号；禁用/换绑时 token_version+1。
--
--    管理员不得少于一位（应用层事务内实时 COUNT，不缓存）：
--      · 不能停用自己、不能取消自己的 ROLE_ADMIN（先判这条）；
--      · 最后一个 active 且持 ROLE_ADMIN 的用户不可停用、不可取消 ROLE_ADMIN；
--      · 角色全量替换且不可清空；禁用/解禁 CAS 更新 status，禁用同时 token_version+1。
--
--    注册邀请（registration_invite）兑换只授 ROLE_NORMAL，不能产生管理员；
--    不设 channel='admin'（daily 已把激活码方案换成本文的自举随机密码）。
