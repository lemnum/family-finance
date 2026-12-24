package io.github.lemnum.finance.application.usecase;

import io.github.lemnum.finance.application.domain.ApiException;
import io.github.lemnum.finance.application.domain.Body;
import io.github.lemnum.finance.application.domain.Core;
import io.github.lemnum.finance.application.domain.JsonUtil;
import io.github.lemnum.finance.application.domain.Rows;
import io.github.lemnum.finance.application.port.SqlGateway;
import io.github.lemnum.finance.common.business.AuthRules;
import io.github.lemnum.finance.common.business.LedgerRoleRules;
import io.github.lemnum.finance.common.domain.LedgerPermissions;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 平台管理端：用户、角色、能力、配置、注册邀请、系统日志、账本角色模板。 */
@Service
public class AdminService {
    private final SqlGateway db;
    private final AccessService access;

    public AdminService(SqlGateway db, AccessService access) {
        this.db = db;
        this.access = access;
    }

    private static int pageParam(String s) {
        if (s == null || s.isBlank()) return 1;
        try {
            int p = Integer.parseInt(s);
            if (p < 1) throw new Exception();
            return p;
        } catch (Exception e) {
            throw ApiException.of(1018, "page 非法");
        }
    }

    private static int sizeParam(String s) {
        if (s == null || s.isBlank()) return 20;
        try {
            int p = Integer.parseInt(s);
            if (p < 1 || p > 100) throw new Exception();
            return p;
        } catch (Exception e) {
            throw ApiException.of(1018, "size 须在 1..100");
        }
    }

    private static Map<String, Object> page(List<Map<String, Object>> items, int total, int page, int size) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", total);
        out.put("page", page);
        out.put("size", size);
        out.put("hasMore", page * size < total);
        return out;
    }

    // ---------------- 概览 ----------------

    /** 管理员专区首页概览：用户 / 账本 / 今日短信 / 可用邀请。「今天」按服务器时区自然日算。 */
    public Map<String, Object> overview(String operatorId) {
        access.requireSystem(operatorId, "admin.overview");
        ZoneId zone = ZoneId.systemDefault();
        long sinceToday = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli();
        long now = Core.now();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("userCount", db.count("SELECT COUNT(*) FROM sys_user WHERE deleted_seq=0"));
        out.put("activeUserCount", db.count("SELECT COUNT(*) FROM sys_user WHERE deleted_seq=0 AND status='active'"));
        out.put("disabledUserCount", db.count("SELECT COUNT(*) FROM sys_user WHERE deleted_seq=0 AND status='disabled'"));
        out.put("todayNewUsers", db.count("SELECT COUNT(*) FROM sys_user WHERE deleted_seq=0 AND registered_at>=?", sinceToday));
        out.put("ledgerCount", db.count("SELECT COUNT(*) FROM ledger"));
        out.put("ledgerMemberCount", db.count("SELECT COUNT(*) FROM ledger_member WHERE deleted_seq=0 AND status='active'"));
        out.put("todaySmsCount", db.count("SELECT COUNT(*) FROM sms_send_log WHERE result='ok' AND created_at>=?", sinceToday));
        out.put("usableInviteCount", db.count(
                "SELECT COUNT(*) FROM registration_invite WHERE deleted_seq=0 AND status='pending' AND expire_at>? AND used_count<max_uses",
                now));
        return out;
    }

    // ---------------- 用户 ----------------

    private Map<String, Object> userRow(String userId) {
        Map<String, Object> u = db.queryOne("SELECT * FROM sys_user WHERE id=? AND deleted_seq=0", userId);
        if (u == null) throw ApiException.of(4009, "用户不存在");
        List<String> roles = access.roleCodes(userId);
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", userId);
        v.put("username", Rows.str(u, "username"));
        v.put("nickname", Rows.str(u, "nickname"));
        v.put("status", Rows.str(u, "status"));
        v.put("registerSource", Rows.str(u, "register_source"));
        v.put("roles", roles);
        v.put("isAdmin", roles.contains("ROLE_ADMIN"));
        v.put("registeredAt", Rows.lng(u, "registered_at"));
        v.put("activatedAt", Rows.lng(u, "activated_at"));
        v.put("lastLoginAt", Rows.lng(u, "last_login_at"));
        return v;
    }

    public List<String> activeAdminIds() {
        List<Map<String, Object>> rows = db.query(
                "SELECT DISTINCT u.id FROM sys_user u JOIN sys_user_role ur ON ur.user_id=u.id AND ur.deleted_seq=0 "
                        + "JOIN sys_role r ON r.id=ur.role_id AND r.role_code='ROLE_ADMIN' AND r.deleted_seq=0 "
                        + "WHERE u.status='active' AND u.deleted_seq=0");
        List<String> out = new ArrayList<>();
        for (Map<String, Object> r : rows) out.add(Rows.str(r, "id"));
        return out;
    }

    private Map<String, Object> userDetail(String operatorId, String userId) {
        Map<String, Object> v = userRow(userId);
        List<Map<String, Object>> identities = new ArrayList<>();
        for (Map<String, Object> i : db.query(
                "SELECT provider, verified, allow_login, last_login_at FROM sys_user_identity WHERE user_id=? AND deleted_seq=0 ORDER BY provider",
                userId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("provider", Rows.str(i, "provider"));
            m.put("verified", Rows.bool(i, "verified"));
            m.put("allowLogin", Rows.bool(i, "allow_login"));
            m.put("lastLoginAt", Rows.lng(i, "last_login_at"));
            identities.add(m);
        }
        List<Map<String, Object>> caps = new ArrayList<>();
        for (Map<String, Object> c : db.query("SELECT cap_code, cap_value FROM sys_user_capability WHERE user_id=? ORDER BY cap_code", userId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("capCode", Rows.str(c, "cap_code"));
            m.put("capValue", Rows.lng(c, "cap_value"));
            caps.add(m);
        }
        v.put("identities", identities);
        v.put("capabilities", caps);
        v.put("isSelf", operatorId.equals(userId));
        List<String> admins = activeAdminIds();
        v.put("isLastActiveAdmin", admins.size() == 1 && admins.contains(userId));
        return v;
    }

    public Map<String, Object> listUsers(String operatorId, Map<String, String> params) {
        access.requireSystem(operatorId, "user.view");
        int page = pageParam(params.get("page"));
        int size = sizeParam(params.get("size"));
        StringBuilder where = new StringBuilder(" WHERE u.deleted_seq=0");
        List<Object> args = new ArrayList<>();
        String keyword = params.get("keyword");
        if (keyword != null && !keyword.isBlank()) {
            where.append(" AND (u.username LIKE ? OR u.nickname LIKE ?)");
            args.add("%" + keyword + "%");
            args.add("%" + keyword + "%");
        }
        String status = params.get("status");
        if (status != null && !status.isBlank()) {
            if (!List.of("pending", "active", "disabled").contains(status)) throw ApiException.of(1018, "status 非法");
            where.append(" AND u.status=?");
            args.add(status);
        }
        String roleCode = params.get("roleCode");
        if (roleCode != null && !roleCode.isBlank()) {
            where.append(" AND EXISTS (SELECT 1 FROM sys_user_role ur JOIN sys_role r ON r.id=ur.role_id "
                    + "WHERE ur.user_id=u.id AND ur.deleted_seq=0 AND r.role_code=?)");
            args.add(roleCode);
        }
        long total = db.count("SELECT COUNT(*) FROM sys_user u" + where, args.toArray());
        List<Object> pagedArgs = new ArrayList<>(args);
        pagedArgs.add(size);
        pagedArgs.add((page - 1) * size);
        List<Map<String, Object>> rows = db.query(
                "SELECT u.id FROM sys_user u" + where + " ORDER BY u.registered_at DESC, u.id DESC LIMIT ? OFFSET ?",
                pagedArgs.toArray());
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) items.add(userRow(Rows.str(r, "id")));
        return page(items, (int) total, page, size);
    }

    public Map<String, Object> getUser(String operatorId, String userId) {
        access.requireSystem(operatorId, "user.view");
        Map<String, Object> u = db.queryOne("SELECT id FROM sys_user WHERE id=? AND deleted_seq=0", userId);
        if (u == null) throw ApiException.of(4009, "用户不存在");
        return userDetail(operatorId, userId);
    }

    @Transactional
    public Map<String, Object> updateUserStatus(String operatorId, String userId, Map<String, Object> raw) {
        access.requireSystem(operatorId, "user.disable");
        Body b = Body.of(raw);
        String status = b.optStr("status");
        if (!"active".equals(status) && !"disabled".equals(status)) throw ApiException.of(1001, "status 非法");
        Map<String, Object> u = db.queryOne("SELECT * FROM sys_user WHERE id=? AND deleted_seq=0", userId);
        if (u == null) throw ApiException.of(4009, "用户不存在");
        String cur = Rows.str(u, "status");
        if ("pending".equals(cur)) throw ApiException.of(5001, "待激活账号不可启停");
        if (status.equals(cur)) return userDetail(operatorId, userId);
        if ("disabled".equals(status)) {
            if (operatorId.equals(userId)) throw ApiException.of(3010, "不能停用自己");
            List<String> admins = activeAdminIds();
            if (access.isAdmin(userId) && "active".equals(cur) && admins.size() <= 1 && admins.contains(userId)) {
                throw ApiException.of(3012, "最后一个管理员不可停用或降级");
            }
        }
        long now = Core.now();
        int c = "disabled".equals(status)
                ? db.update("UPDATE sys_user SET status='disabled', disabled_at=?, token_version=token_version+1 WHERE id=? AND status=?",
                now, userId, cur)
                : db.update("UPDATE sys_user SET status='active', disabled_at=NULL, token_version=token_version+1 WHERE id=? AND status=?",
                userId, cur);
        if (c == 0) throw ApiException.of(5001, "数据已被其他操作修改，请刷新重试");
        access.adminLog(operatorId, "user", userId, "user.status.update", Map.of("status", cur), Map.of("status", status));
        return userDetail(operatorId, userId);
    }

    @Transactional
    public Map<String, Object> assignRoles(String operatorId, String userId, Map<String, Object> raw) {
        access.requireSystem(operatorId, "user.role.assign");
        Body b = Body.of(raw);
        List<String> roleCodes = b.optStringList("roleCodes");
        if (roleCodes == null || roleCodes.isEmpty()) throw ApiException.of(1001, "至少要给这个账号留一个角色");
        Map<String, Object> u = db.queryOne("SELECT * FROM sys_user WHERE id=? AND deleted_seq=0", userId);
        if (u == null) throw ApiException.of(4009, "用户不存在");
        Set<String> target = new LinkedHashSet<>(roleCodes);
        Map<String, String> roleIdByCode = new LinkedHashMap<>();
        for (String code : target) {
            Map<String, Object> role = db.queryOne("SELECT id, role_code FROM sys_role WHERE role_code=? AND deleted_seq=0", code);
            if (role == null) throw ApiException.of(1015, "角色不存在：" + code);
            roleIdByCode.put(code, Rows.str(role, "id"));
        }
        List<String> current = access.roleCodes(userId);
        Set<String> currentSet = new LinkedHashSet<>(current);
        if (operatorId.equals(userId) && currentSet.contains("ROLE_ADMIN") && !target.contains("ROLE_ADMIN")) {
            throw ApiException.of(3011, "不能取消自己的管理员角色");
        }
        List<String> admins = activeAdminIds();
        if ("active".equals(Rows.str(u, "status")) && currentSet.contains("ROLE_ADMIN") && !target.contains("ROLE_ADMIN")
                && admins.size() <= 1 && admins.contains(userId)) {
            throw ApiException.of(3012, "最后一个管理员不可停用或降级");
        }
        if (currentSet.equals(target)) return userDetail(operatorId, userId);
        long now = Core.now();
        // 全量替换
        for (Map<String, Object> row : db.query("SELECT * FROM sys_user_role WHERE user_id=? AND deleted_seq=0", userId)) {
            String roleId = Rows.str(row, "role_id");
            Map<String, Object> role = db.queryOne("SELECT role_code FROM sys_role WHERE id=?", roleId);
            String code = Rows.str(role, "role_code");
            if (!target.contains(code)) {
                db.update("UPDATE sys_user_role SET deleted_seq=?, deleted_at=? WHERE id=?", now, now, Rows.str(row, "id"));
            }
        }
        for (Map.Entry<String, String> e : roleIdByCode.entrySet()) {
            if (currentSet.contains(e.getKey())) continue;
            db.update("INSERT INTO sys_user_role(id, user_id, role_id, granted_by_user_id, granted_at) VALUES (?,?,?,?,?)",
                    Core.ulid(), userId, e.getValue(), operatorId, now);
        }
        access.adminLog(operatorId, "user", userId, "user.role.update", current, new ArrayList<>(target));
        return userDetail(operatorId, userId);
    }

    @Transactional
    public Map<String, Object> putCapabilities(String operatorId, String userId, Map<String, Object> raw) {
        access.requireSystem(operatorId, "user.capability.override");
        Body b = Body.of(raw);
        Map<String, Object> u = db.queryOne("SELECT id FROM sys_user WHERE id=? AND deleted_seq=0", userId);
        if (u == null) throw ApiException.of(4009, "用户不存在");
        List<Object> items = b.optList("items", "items");
        if (items == null) throw ApiException.of(1001, "items 不能为空");
        long now = Core.now();
        for (Object o : items) {
            if (!(o instanceof Map<?, ?> m)) throw ApiException.of(1001, "items 元素格式错误");
            Body ib = Body.of(castMap(m));
            String capCode = ib.optStr("capCode");
            if (capCode == null || !List.of("max_ledgers").contains(capCode)) throw ApiException.of(1005, "capCode 非法");
            Long capValue = ib.optLong("capValue", "capValue");
            if (capValue == null) throw ApiException.of(1001, "capValue 不能为空");
            Map<String, Object> existing = db.queryOne(
                    "SELECT * FROM sys_user_capability WHERE user_id=? AND cap_code=?", userId, capCode);
            if (existing == null) {
                db.update("INSERT INTO sys_user_capability(id, user_id, cap_code, cap_value, updated_by_user_id, updated_at) VALUES (?,?,?,?,?,?)",
                        Core.ulid(), userId, capCode, capValue, operatorId, now);
            } else {
                db.update("UPDATE sys_user_capability SET cap_value=?, updated_by_user_id=?, updated_at=? WHERE id=?",
                        capValue, operatorId, now, Rows.str(existing, "id"));
            }
        }
        access.adminLog(operatorId, "user", userId, "user.capability.update", null, Map.of("items", items));
        return userDetail(operatorId, userId);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> m) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : m.entrySet()) out.put(String.valueOf(e.getKey()), e.getValue());
        return out;
    }

    // ---------------- 系统配置 ----------------

    private static List<String> editableBy(String key) {
        if (key.startsWith("registration_")) return List.of("config.registration.write");
        if (key.startsWith("sms_")) return List.of("config.sms.write");
        return List.of();
    }

    private Map<String, Object> configItem(Map<String, Object> r) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("key", Rows.str(r, "config_key"));
        v.put("value", Rows.str(r, "config_value"));
        v.put("valueType", Rows.str(r, "value_type"));
        v.put("remark", Rows.str(r, "remark"));
        v.put("updatedByUserId", Rows.str(r, "updated_by_user_id"));
        v.put("updatedAt", Rows.lng(r, "updated_at"));
        v.put("editableBy", editableBy(Rows.str(r, "config_key")));
        return v;
    }

    public List<Map<String, Object>> getConfig(String operatorId) {
        access.requireSystem(operatorId, "config.read");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : db.query("SELECT * FROM system_config ORDER BY config_key ASC")) out.add(configItem(r));
        return out;
    }

    @Transactional
    public Map<String, Object> putConfig(String operatorId, String key, Map<String, Object> raw) {
        Map<String, Object> row = db.queryOne("SELECT * FROM system_config WHERE config_key=?", key);
        if (row == null) throw ApiException.of(1031, "配置键不存在或不允许修改");
        List<String> need = editableBy(key);
        if (need.isEmpty()) throw ApiException.of(1031, "配置键不存在或不允许修改");
        access.requireSystem(operatorId, need.get(0));
        Body b = Body.of(raw);
        String value = b.optStr("value");
        if (value == null) throw ApiException.of(1001, "value 不能为空");
        validateConfig(key, value);
        long now = Core.now();
        String before = Rows.str(row, "config_value");
        db.update("UPDATE system_config SET config_value=?, updated_by_user_id=?, updated_at=? WHERE config_key=?",
                value, operatorId, now, key);
        access.adminLog(operatorId, "system_config", key, "config.write",
                Map.of("key", key, "value", before), Map.of("key", key, "value", value));
        return configItem(db.queryOne("SELECT * FROM system_config WHERE config_key=?", key));
    }

    private static void validateConfig(String key, String value) {
        switch (key) {
            case "registration_open" -> {
                if (!"true".equals(value) && !"false".equals(value)) throw ApiException.of(1031, "registration_open 须为 true/false");
            }
            case "registration_invite_channels" -> {
                if (value.isBlank()) throw ApiException.of(1031, "渠道不能为空");
                Set<String> seen = new LinkedHashSet<>();
                for (String c : value.split(",")) {
                    String s = c.trim();
                    if (!"code".equals(s) && !"phone".equals(s)) throw ApiException.of(1031, "渠道只能是 code/phone");
                    if (!seen.add(s)) throw ApiException.of(1031, "渠道重复");
                }
            }
            case "registration_invite_ttl_hours" -> intRange(value, 1, 720, key);
            case "registration_invite_max_uses" -> intRange(value, 1, 50, key);
            case "sms_interval_seconds" -> intRange(value, 1, 600, key);
            case "sms_daily_per_phone" -> intRange(value, 1, 100, key);
            case "sms_hourly_per_ip" -> intRange(value, 1, 1000, key);
            case "sms_daily_total_alert" -> intRange(value, 1, 100000, key);
            default -> throw ApiException.of(1031, "配置键不允许修改");
        }
    }

    private static void intRange(String value, int min, int max, String key) {
        try {
            int v = Integer.parseInt(value);
            if (v < min || v > max) throw new Exception();
        } catch (Exception e) {
            throw ApiException.of(1031, key + " 须为 " + min + "–" + max + " 的整数");
        }
    }

    // ---------------- 注册邀请 ----------------

    private Map<String, Object> regInviteView(Map<String, Object> r) {
        long now = Core.now();
        int max = Rows.integer(r, "max_uses", 0);
        int used = Rows.integer(r, "used_count", 0);
        long expireAt = Rows.lng(r, "expire_at", 0);
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", Rows.str(r, "id"));
        v.put("code", Rows.str(r, "code"));
        v.put("channel", Rows.str(r, "channel"));
        v.put("targetValue", Rows.str(r, "target_value"));
        v.put("maxUses", max);
        v.put("usedCount", used);
        v.put("remainingUses", Math.max(0, max - used));
        v.put("status", Rows.str(r, "status"));
        v.put("expired", expireAt <= now);
        v.put("usable", "pending".equals(Rows.str(r, "status")) && expireAt > now && used < max);
        v.put("expireAt", expireAt);
        v.put("createdByUserId", Rows.str(r, "created_by_user_id"));
        v.put("createdAt", Rows.lng(r, "created_at"));
        return v;
    }

    public Map<String, Object> listRegInvites(String operatorId, Map<String, String> params) {
        access.requireSystem(operatorId, "invite.manage");
        int page = pageParam(params.get("page"));
        int size = sizeParam(params.get("size"));
        StringBuilder where = new StringBuilder(" WHERE deleted_seq=0");
        List<Object> args = new ArrayList<>();
        String status = params.get("status");
        if (status != null && !status.isBlank() && !"all".equals(status)) {
            if (!List.of("pending", "revoked").contains(status)) throw ApiException.of(1018, "status 非法");
            where.append(" AND status=?");
            args.add(status);
        }
        String channel = params.get("channel");
        if (channel != null && !channel.isBlank()) {
            if (!List.of("code", "phone").contains(channel)) throw ApiException.of(1018, "channel 非法");
            where.append(" AND channel=?");
            args.add(channel);
        }
        long total = db.count("SELECT COUNT(*) FROM registration_invite" + where, args.toArray());
        List<Object> pagedArgs = new ArrayList<>(args);
        pagedArgs.add(size);
        pagedArgs.add((page - 1) * size);
        List<Map<String, Object>> rows = db.query(
                "SELECT * FROM registration_invite" + where + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                pagedArgs.toArray());
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) items.add(regInviteView(r));
        return page(items, (int) total, page, size);
    }

    @Transactional
    public Map<String, Object> createRegInvite(String operatorId, Map<String, Object> raw) {
        access.requireSystem(operatorId, "invite.manage");
        Body b = Body.of(raw);
        String channel = b.optStr("channel");
        if (channel == null) throw ApiException.of(1001, "channel 不能为空");
        String channels = db.str("SELECT config_value FROM system_config WHERE config_key='registration_invite_channels'");
        if (channels == null || channels.isBlank()) channels = "code,phone";
        Set<String> allowed = new LinkedHashSet<>();
        for (String c : channels.split(",")) allowed.add(c.trim());
        if (!allowed.contains(channel)) throw ApiException.of(1030, "该邀请方式暂未开放");
        String target = b.optStr("targetValue");
        if ("code".equals(channel)) {
            if (target != null) throw ApiException.of(1030, "code 渠道不能指定 targetValue");
        } else if ("phone".equals(channel)) {
            if (target == null || !AuthRules.isValidPhone(target)) throw ApiException.of(1017, "手机号格式不正确");
        } else {
            throw ApiException.of(1030, "该邀请方式暂未开放");
        }
        Integer ttl = b.optInt("ttlHours", "ttlHours");
        if (ttl == null) ttl = Integer.parseInt(db.str("SELECT config_value FROM system_config WHERE config_key='registration_invite_ttl_hours'"));
        if (ttl < 1 || ttl > 720) throw ApiException.of(1001, "ttlHours 须在 1..720");
        Integer maxUses = b.optInt("maxUses", "maxUses");
        if (maxUses == null) maxUses = Integer.parseInt(db.str("SELECT config_value FROM system_config WHERE config_key='registration_invite_max_uses'"));
        if (maxUses < 1 || maxUses > 50) throw ApiException.of(1001, "maxUses 须在 1..50");
        long now = Core.now();
        String code = Core.inviteCode(8);
        String id = Core.ulid();
        for (int i = 0; i < 5; i++) {
            if (db.count("SELECT COUNT(*) FROM registration_invite WHERE code=? AND deleted_seq=0", code) == 0) break;
            code = Core.inviteCode(8);
        }
        db.update("INSERT INTO registration_invite(id, code, channel, target_value, max_uses, used_count, status, expire_at, created_by_user_id, created_at) "
                        + "VALUES (?,?,?,?,?,0,'pending',?,?,?)",
                id, code, channel, target, maxUses, now + ttl * 3600_000L, operatorId, now);
        access.adminLog(operatorId, "registration_invite", id, "invite.create", null,
                Map.of("code", code, "channel", channel, "maxUses", maxUses));
        return regInviteView(db.queryOne("SELECT * FROM registration_invite WHERE id=?", id));
    }

    @Transactional
    public Map<String, Object> revokeRegInvite(String operatorId, String inviteId) {
        access.requireSystem(operatorId, "invite.manage");
        Map<String, Object> r = db.queryOne("SELECT * FROM registration_invite WHERE id=? AND deleted_seq=0", inviteId);
        if (r == null) throw ApiException.of(4010, "注册邀请不存在或不可见");
        if (!"pending".equals(Rows.str(r, "status")) || Rows.integer(r, "used_count", 0) >= Rows.integer(r, "max_uses", 0)) {
            throw ApiException.of(5010, "注册邀请已失效、已撤销或名额已用完");
        }
        int c = db.update("UPDATE registration_invite SET status='revoked' WHERE id=? AND status='pending'", inviteId);
        if (c == 0) throw ApiException.of(5010, "注册邀请已失效");
        access.adminLog(operatorId, "registration_invite", inviteId, "invite.revoke",
                Map.of("status", "pending"), Map.of("status", "revoked"));
        return regInviteView(db.queryOne("SELECT * FROM registration_invite WHERE id=?", inviteId));
    }

    // ---------------- 系统日志 ----------------

    public Map<String, Object> listAdminLogs(String operatorId, Map<String, String> params) {
        access.requireSystem(operatorId, "admin.log.view");
        int page = pageParam(params.get("page"));
        int size = sizeParam(params.get("size"));
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        for (String k : List.of("targetType", "targetId", "operatorUserId")) {
            String col = switch (k) {
                case "targetType" -> "target_type";
                case "targetId" -> "target_id";
                default -> "operator_user_id";
            };
            String v = params.get(k);
            if (v != null && !v.isBlank()) {
                where.append(" AND ").append(col).append("=?");
                args.add(v);
            }
        }
        String from = params.get("from");
        String to = params.get("to");
        if (from != null && !from.isBlank()) {
            where.append(" AND created_at>=?").append("");
            args.add(parseLongParam(from));
        }
        if (to != null && !to.isBlank()) {
            where.append(" AND created_at<=?");
            args.add(parseLongParam(to));
        }
        long total = db.count("SELECT COUNT(*) FROM sys_admin_log" + where, args.toArray());
        List<Object> pagedArgs = new ArrayList<>(args);
        pagedArgs.add(size);
        pagedArgs.add((page - 1) * size);
        List<Map<String, Object>> rows = db.query(
                "SELECT * FROM sys_admin_log" + where + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?", pagedArgs.toArray());
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("id", Rows.str(r, "id"));
            v.put("operatorUserId", Rows.str(r, "operator_user_id"));
            v.put("targetType", Rows.str(r, "target_type"));
            v.put("targetId", Rows.str(r, "target_id"));
            v.put("action", Rows.str(r, "action"));
            // before/after 里既可能是对象（改配置、改状态），也可能是数组（改角色），统一按通用 JSON 解析
            v.put("before", JsonUtil.parse(Rows.str(r, "before_json")));
            v.put("after", JsonUtil.parse(Rows.str(r, "after_json")));
            v.put("requestId", Rows.str(r, "request_id"));
            v.put("createdAt", Rows.lng(r, "created_at"));
            items.add(v);
        }
        return page(items, (int) total, page, size);
    }

    private static long parseLongParam(String s) {
        try {
            return Long.parseLong(s);
        } catch (Exception e) {
            throw ApiException.of(1018, "时间参数非法");
        }
    }

    // ---------------- 账本角色模板 ----------------

    private Map<String, Object> roleTemplateView(String roleCode) {
        Map<String, Object> role = db.queryOne("SELECT * FROM ledger_role_template WHERE role_code=?", roleCode);
        if (role == null) throw ApiException.of(1015, "角色模板不存在");
        List<Map<String, Object>> perms = new ArrayList<>();
        for (String perm : LedgerPermissions.SWITCHABLE) {
            Map<String, Object> p = db.queryOne(
                    "SELECT allow FROM ledger_role_template_permission WHERE role_code=? AND perm_code=?", roleCode, perm);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("permCode", perm);
            m.put("allow", p != null && Rows.bool(p, "allow"));
            perms.add(m);
        }
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("roleCode", roleCode);
        v.put("roleName", Rows.str(role, "role_name"));
        v.put("isBuiltin", Rows.bool(role, "is_builtin"));
        v.put("sortOrder", Rows.lng(role, "sort_order"));
        v.put("permissions", perms);
        return v;
    }

    public Map<String, Object> getRoleTemplates(String operatorId) {
        access.requireSystem(operatorId, "ledger.role.template");
        List<Map<String, Object>> roles = new ArrayList<>();
        for (Map<String, Object> r : db.query("SELECT role_code FROM ledger_role_template ORDER BY sort_order ASC")) {
            roles.add(roleTemplateView(Rows.str(r, "role_code")));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("roles", roles);
        return out;
    }

    @Transactional
    public Map<String, Object> putRoleTemplatePermission(String operatorId, String roleCode, String permCode, Map<String, Object> raw) {
        access.requireSystem(operatorId, "ledger.role.template");
        if (db.count("SELECT COUNT(*) FROM ledger_role_template WHERE role_code=?", roleCode) == 0) {
            throw ApiException.of(1015, "角色模板不存在");
        }
        if (!LedgerPermissions.SWITCHABLE.contains(permCode)) throw ApiException.of(1016, "权限点不可在矩阵中开关");
        Body b = Body.of(raw);
        Integer allow = b.optInt("allow", "allow");
        if (allow == null || (allow != 0 && allow != 1)) throw ApiException.of(1001, "allow 须为 0 或 1");
        if (!LedgerRoleRules.canGrantPermission(roleCode, allow == 1)) throw ApiException.of(1016, "审计者不可授予写权限");
        Map<String, Object> row = db.queryOne(
                "SELECT * FROM ledger_role_template_permission WHERE role_code=? AND perm_code=?", roleCode, permCode);
        long now = Core.now();
        Integer before = row == null ? 0 : Rows.integer(row, "allow", 0);
        if (row == null) {
            db.update("INSERT INTO ledger_role_template_permission(id, role_code, perm_code, allow, updated_by_user_id, updated_at) VALUES (?,?,?,?,?,?)",
                    Core.ulid(), roleCode, permCode, allow, operatorId, now);
        } else {
            db.update("UPDATE ledger_role_template_permission SET allow=?, updated_by_user_id=?, updated_at=? WHERE id=?",
                    allow, operatorId, now, Rows.str(row, "id"));
        }
        access.adminLog(operatorId, "ledger_role_template", roleCode, "ledger_role_template.write",
                Map.of("permCode", permCode, "allow", before), Map.of("permCode", permCode, "allow", allow));
        return roleTemplateView(roleCode);
    }
}
