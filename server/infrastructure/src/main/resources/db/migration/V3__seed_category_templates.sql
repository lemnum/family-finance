-- ============================================================================
-- 家庭记账 · V3 预设类别模板种子（平台级，只读）
-- 依据：docs/api/master.md §1（GET /api/category-templates）与 docs/db/schema.md §4.12
-- 内容：模板 family_default（家庭常用），共 28 个节点（收入 6 + 支出 22，含 12 个二级类别）
-- 口径：
--   * 固定可读 ID（ct_ 前缀），供建账/手动套用时按 parent_id 复制；运行期类别用新 ULID
--   * 二级 parent_id 指向本模板内的根节点 id
--   * 时间列取迁移执行时刻（UTC 毫秒），与 V2 一致
-- ============================================================================

INSERT INTO category_template (id, template_key, template_name, parent_id, direction, name, color, sort_order, created_at, updated_at) VALUES
-- ---------------- 收入（6，均为根节点）----------------
 ('ct_fd_inc_salary',  'family_default', '家庭常用', NULL, 'income', '工资',     '#2E7D32', 10, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_inc_bonus',   'family_default', '家庭常用', NULL, 'income', '奖金',     '#43A047', 20, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_inc_invest',  'family_default', '家庭常用', NULL, 'income', '投资收益', '#00897B', 30, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_inc_parttime','family_default', '家庭常用', NULL, 'income', '兼职副业', '#3949AB', 40, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_inc_gift',    'family_default', '家庭常用', NULL, 'income', '红包礼金', '#8E24AA', 50, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_inc_other',   'family_default', '家庭常用', NULL, 'income', '其他收入', '#757575', 60, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),

-- ---------------- 支出：根节点（10）----------------
 ('ct_fd_exp_food',      'family_default', '家庭常用', NULL, 'expense', '餐饮',     '#EF6C00', 10, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_exp_transport', 'family_default', '家庭常用', NULL, 'expense', '交通',     '#1565C0', 20, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_exp_housing',   'family_default', '家庭常用', NULL, 'expense', '居住',     '#6D4C41', 30, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_exp_shopping',  'family_default', '家庭常用', NULL, 'expense', '购物',     '#AD1457', 40, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_exp_life',      'family_default', '家庭常用', NULL, 'expense', '生活服务', '#5E35B1', 50, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_exp_medical',   'family_default', '家庭常用', NULL, 'expense', '医疗健康', '#C62828', 60, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_exp_education', 'family_default', '家庭常用', NULL, 'expense', '教育学习', '#283593', 70, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_exp_leisure',   'family_default', '家庭常用', NULL, 'expense', '休闲娱乐', '#D81B60', 80, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_exp_social',    'family_default', '家庭常用', NULL, 'expense', '人情往来', '#8D6E63', 90, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_exp_other',     'family_default', '家庭常用', NULL, 'expense', '其他支出', '#757575', 100, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),

-- ---------------- 支出：二级（12）----------------
 ('ct_fd_exp_food_meals',    'family_default', '家庭常用', 'ct_fd_exp_food',      'expense', '三餐',     '#FB8C00', 11, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_exp_food_grocery',  'family_default', '家庭常用', 'ct_fd_exp_food',      'expense', '买菜',     '#FFA726', 12, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_exp_food_takeout',  'family_default', '家庭常用', 'ct_fd_exp_food',      'expense', '外卖',     '#FF9800', 13, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_exp_food_snacks',   'family_default', '家庭常用', 'ct_fd_exp_food',      'expense', '零食饮料', '#FFB74D', 14, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),

 ('ct_fd_exp_trans_public',  'family_default', '家庭常用', 'ct_fd_exp_transport', 'expense', '公交地铁', '#42A5F5', 21, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_exp_trans_taxi',    'family_default', '家庭常用', 'ct_fd_exp_transport', 'expense', '打车',     '#64B5F6', 22, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_exp_trans_car',     'family_default', '家庭常用', 'ct_fd_exp_transport', 'expense', '加油停车', '#90CAF9', 23, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),

 ('ct_fd_exp_house_rent',    'family_default', '家庭常用', 'ct_fd_exp_housing',   'expense', '房租房贷', '#8D6E63', 31, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_exp_house_util',    'family_default', '家庭常用', 'ct_fd_exp_housing',   'expense', '水电燃气', '#A1887F', 32, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_exp_house_maint',   'family_default', '家庭常用', 'ct_fd_exp_housing',   'expense', '物业维修', '#BCAAA4', 33, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),

 ('ct_fd_exp_shop_daily',    'family_default', '家庭常用', 'ct_fd_exp_shopping',  'expense', '日用百货', '#D81B60', 41, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000),
 ('ct_fd_exp_shop_clothes',  'family_default', '家庭常用', 'ct_fd_exp_shopping',  'expense', '服饰',     '#EC407A', 42, CAST(strftime('%s','now') AS INTEGER) * 1000, CAST(strftime('%s','now') AS INTEGER) * 1000);
