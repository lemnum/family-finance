-- 手机号注册邀请渠道默认开放（与 baby-growth 对齐：code,phone）
UPDATE system_config SET config_value='code,phone' WHERE config_key='registration_invite_channels' AND config_value='code';

-- 管理端概览权限点（独立于 user.view；ROLE_ADMIN is_super 短路仍会全量放行，授权行保证矩阵显示一致）
INSERT INTO sys_permission (id, perm_code, perm_name, scope, perm_group, is_sensitive, sort_no) VALUES
 ('perm_sys_admin_overview', 'admin.overview', '查看管理端概览', 'system', 'overview', 0, 5);
INSERT INTO sys_role_permission (id, role_id, perm_id, deleted_seq, deleted_at) VALUES
 ('rp_admin_admin_overview', 'role_admin', 'perm_sys_admin_overview', 0, NULL);
