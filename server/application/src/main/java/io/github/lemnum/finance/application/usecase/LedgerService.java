package io.github.lemnum.finance.application.usecase;

import io.github.lemnum.finance.application.domain.ApiException;
import io.github.lemnum.finance.application.domain.Body;
import io.github.lemnum.finance.application.domain.Core;
import io.github.lemnum.finance.application.domain.Rows;
import io.github.lemnum.finance.application.port.SqlGateway;
import io.github.lemnum.finance.common.business.AuthRules;
import io.github.lemnum.finance.common.business.LedgerRoleRules;
import io.github.lemnum.finance.common.domain.LedgerPermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 账本、成员、角色权限矩阵、账本邀请。 */
@Service
public class LedgerService {
    private final SqlGateway db;
    private final AccessService access;
    private final TemplateSupport templates;

    public LedgerService(SqlGateway db, AccessService access, TemplateSupport templates) {
        this.db = db;
        this.access = access;
        this.templates = templates;
    }

    // ---------------- 账本 ----------------

    public List<Map<String, Object>> listLedgers(String userId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : db.query(
                "SELECT l.id FROM ledger l JOIN ledger_member m ON m.ledger_id=l.id "
                        + "WHERE m.user_id=? AND m.status='active' AND m.deleted_seq=0 ORDER BY l.created_at ASC", userId)) {
            out.add(access.ledgerView(Rows.str(r, "id"), userId));
        }
        return out;
    }

    @Transactional
    public Map<String, Object> createLedger(String userId, Map<String, Object> raw) {
        access.requireSystem(userId, "ledger.create");
        Body b = Body.of(raw);
        String name = b.optStr("name");
        if (name == null || name.isBlank()) throw ApiException.of(1001, "账本名称不能为空");
        name = name.trim();
        if (name.length() > 32) throw ApiException.of(1004, "账本名称不能超过 32 字符");
        String currency = b.optStr("currency");
        if (currency == null) currency = "CNY";
        if (!"CNY".equals(currency)) throw ApiException.of(1017, "V1 仅支持人民币（CNY）");
        String templateKey = b.optStr("templateKey");
        if (templateKey != null && db.count("SELECT COUNT(*) FROM category_template WHERE template_key=?", templateKey) == 0) {
            throw ApiException.of(4011, "类别模板不存在");
        }
        long now = Core.now();
        String ledgerId = Core.ulid();
        String genesis = Core.sha256Hex(ledgerId);
        db.update("INSERT INTO ledger(id, name, currency, status, chain_head_seq, chain_head_hash, created_by_user_id, owner_member_id, created_at, updated_at) "
                        + "VALUES (?,?,?,'active',0,?,?,NULL,?,?)",
                ledgerId, name, currency, genesis, userId, now, now);
        String memberId = Core.ulid();
        db.update("INSERT INTO ledger_member(id, ledger_id, user_id, role_code, status, joined_at, created_at, updated_at) "
                        + "VALUES (?,?,?,?, 'active', ?, ?, ?)",
                memberId, ledgerId, userId, LedgerRoleRules.MAINTAINER, now, now, now);
        db.update("UPDATE ledger SET owner_member_id=? WHERE id=?", memberId, ledgerId);

        // 模板层 → 实例层整份拷贝
        for (Map<String, Object> tr : db.query("SELECT * FROM ledger_role_template ORDER BY sort_order ASC")) {
            String roleCode = Rows.str(tr, "role_code");
            db.update("INSERT INTO ledger_role(id, ledger_id, role_code, role_name, is_builtin, sort_order, updated_at, updated_by_user_id) "
                            + "VALUES (?,?,?,?,?,?,?,?)",
                    Core.ulid(), ledgerId, roleCode, Rows.str(tr, "role_name"), Rows.integer(tr, "is_builtin", 0),
                    Rows.integer(tr, "sort_order", 0), now, userId);
            for (Map<String, Object> tp : db.query(
                    "SELECT * FROM ledger_role_template_permission WHERE role_code=?", roleCode)) {
                db.update("INSERT INTO ledger_role_permission(id, ledger_id, role_code, perm_code, allow, updated_by_user_id, updated_at) "
                                + "VALUES (?,?,?,?,?,?,?)",
                        Core.ulid(), ledgerId, roleCode, Rows.str(tp, "perm_code"), Rows.integer(tp, "allow", 0), userId, now);
            }
        }
        if (templateKey != null) templates.copyTemplate(ledgerId, templateKey);
        access.logEvent(ledgerId, userId, "member.join", "ledger_member", memberId, null, Map.of("roleCode", LedgerRoleRules.MAINTAINER));
        return access.ledgerView(ledgerId, userId);
    }

    public Map<String, Object> getLedger(String userId, String ledgerId) {
        access.requireMember(userId, ledgerId);
        return access.ledgerView(ledgerId, userId);
    }

    @Transactional
    public Map<String, Object> patchLedger(String userId, String ledgerId, Map<String, Object> raw) {
        AccessService.LedgerCtx ctx = access.requireOwner(userId, ledgerId, true);
        Body b = Body.of(raw);
        if (b.isEmpty()) throw ApiException.of(1001, "至少修改一项");
        if (b.has("currency") && b.get("currency") != null && !String.valueOf(b.get("currency")).equals(Rows.str(ctx.ledger(), "currency"))) {
            throw ApiException.of(1019, "币种创建后不可修改");
        }
        Map<String, Object> before = new LinkedHashMap<>();
        Map<String, Object> after = new LinkedHashMap<>();
        String name = Rows.str(ctx.ledger(), "name");
        if (b.has("name")) {
            String newName = b.optStr("name");
            if (newName == null || newName.isBlank()) throw ApiException.of(1001, "账本名称不能为空");
            newName = newName.trim();
            if (newName.length() > 32) throw ApiException.of(1004, "账本名称不能超过 32 字符");
            if (!newName.equals(name)) {
                before.put("name", name);
                after.put("name", newName);
                db.update("UPDATE ledger SET name=?, updated_at=? WHERE id=?", newName, Core.now(), ledgerId);
            }
        }
        if (!after.isEmpty()) access.logEvent(ledgerId, userId, "ledger.settings.write", "ledger", ledgerId, before, after);
        return access.ledgerView(ledgerId, userId);
    }

    @Transactional
    public Map<String, Object> archiveLedger(String userId, String ledgerId) {
        AccessService.LedgerCtx ctx = access.requireOwner(userId, ledgerId, true);
        if ("archived".equals(Rows.str(ctx.ledger(), "status"))) return access.ledgerView(ledgerId, userId);
        long now = Core.now();
        db.update("UPDATE ledger SET status='archived', archived_at=?, archived_by_user_id=?, updated_at=? WHERE id=? AND status='active'",
                now, userId, now, ledgerId);
        access.logEvent(ledgerId, userId, "ledger.settings.write", "ledger", ledgerId,
                Map.of("status", "active"), Map.of("status", "archived"));
        return access.ledgerView(ledgerId, userId);
    }

    // ---------------- 成员 ----------------

    private Map<String, Object> memberView(String ledgerId, Map<String, Object> row, String ownerMemberId,
                                           boolean viewerIsOwner, boolean archived) {
        Map<String, Object> u = db.queryOne("SELECT username, nickname FROM sys_user WHERE id=?", Rows.str(row, "user_id"));
        String roleCode = Rows.str(row, "role_code");
        Map<String, Object> role = db.queryOne("SELECT role_name FROM ledger_role WHERE ledger_id=? AND role_code=?", ledgerId, roleCode);
        boolean isOwner = Rows.str(row, "id").equals(ownerMemberId);
        boolean activeTarget = "active".equals(Rows.str(row, "status")) && Rows.lng(row, "deleted_seq", 0) == 0;
        boolean manageable = viewerIsOwner && !archived && !isOwner && activeTarget;
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", Rows.str(row, "id"));
        v.put("userId", Rows.str(row, "user_id"));
        v.put("username", Rows.str(u, "username"));
        v.put("nickname", Rows.str(u, "nickname"));
        v.put("roleCode", roleCode);
        v.put("roleName", Rows.str(role, "role_name"));
        v.put("isOwner", isOwner);
        v.put("status", Rows.str(row, "status"));
        v.put("joinedAt", Rows.lng(row, "joined_at"));
        v.put("removedAt", Rows.lng(row, "removed_at"));
        v.put("remark", viewerIsOwner ? Rows.str(row, "remark") : null);
        v.put("canRemove", manageable);
        v.put("canRemark", manageable);
        return v;
    }

    public List<Map<String, Object>> listMembers(String userId, String ledgerId, String status) {
        AccessService.LedgerCtx ctx = access.requireLedger(userId, ledgerId, false, null);
        String st = status == null || status.isBlank() ? "active" : status;
        if (!List.of("active", "removed", "all").contains(st)) throw ApiException.of(1018, "status 非法");
        if (!"active".equals(st) && !ctx.owner()) throw ApiException.of(3007, "该操作仅账本创建者可用");
        List<Map<String, Object>> rows;
        if ("active".equals(st)) {
            rows = db.query("SELECT * FROM ledger_member WHERE ledger_id=? AND status='active' AND deleted_seq=0 ORDER BY joined_at ASC", ledgerId);
        } else if ("removed".equals(st)) {
            rows = db.query("SELECT * FROM ledger_member WHERE ledger_id=? AND status='removed' ORDER BY joined_at ASC", ledgerId);
        } else {
            rows = db.query("SELECT * FROM ledger_member WHERE ledger_id=? ORDER BY joined_at ASC", ledgerId);
        }
        String ownerMemberId = Rows.str(ctx.ledger(), "owner_member_id");
        boolean archived = "archived".equals(Rows.str(ctx.ledger(), "status"));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) out.add(memberView(ledgerId, r, ownerMemberId, ctx.owner(), archived));
        return out;
    }

    @Transactional
    public Map<String, Object> changeMemberRole(String userId, String ledgerId, String memberId, Map<String, Object> raw) {
        AccessService.LedgerCtx ctx = access.requireOwner(userId, ledgerId, true);
        Body b = Body.of(raw);
        String roleCode = b.optStr("roleCode");
        if (roleCode == null) throw ApiException.of(1001, "roleCode 不能为空");
        Map<String, Object> m = db.queryOne("SELECT * FROM ledger_member WHERE id=? AND ledger_id=?", memberId, ledgerId);
        if (m == null || "removed".equals(Rows.str(m, "status")) || Rows.lng(m, "deleted_seq", 0) > 0) {
            throw ApiException.of(4008, "成员不存在");
        }
        if (memberId.equals(Rows.str(ctx.ledger(), "owner_member_id"))) {
            throw ApiException.of(3013, "不能修改账本创建者的角色档位");
        }
        if (db.count("SELECT COUNT(*) FROM ledger_role WHERE ledger_id=? AND role_code=?", ledgerId, roleCode) == 0) {
            throw ApiException.of(1015, "角色不存在");
        }
        String before = Rows.str(m, "role_code");
        db.update("UPDATE ledger_member SET role_code=?, updated_at=? WHERE id=?", roleCode, Core.now(), memberId);
        access.logEvent(ledgerId, userId, "member.role.write", "ledger_member", memberId,
                Map.of("roleCode", before), Map.of("roleCode", roleCode));
        return memberView(ledgerId, db.queryOne("SELECT * FROM ledger_member WHERE id=?", memberId),
                Rows.str(ctx.ledger(), "owner_member_id"), true, "archived".equals(Rows.str(ctx.ledger(), "status")));
    }

    @Transactional
    public void removeMember(String userId, String ledgerId, String memberId) {
        AccessService.LedgerCtx ctx = access.requireOwner(userId, ledgerId, true);
        Map<String, Object> m = db.queryOne("SELECT * FROM ledger_member WHERE id=? AND ledger_id=?", memberId, ledgerId);
        if (m == null) throw ApiException.of(4008, "成员不存在");
        if (memberId.equals(Rows.str(ctx.ledger(), "owner_member_id"))) {
            throw ApiException.of(3013, "不能移除账本创建者");
        }
        if ("removed".equals(Rows.str(m, "status"))) throw ApiException.of(5009, "成员已被移除");
        long now = Core.now();
        int c = db.update("UPDATE ledger_member SET status='removed', removed_at=?, removed_by_user_id=?, deleted_seq=?, deleted_at=?, updated_at=? "
                + "WHERE id=? AND status='active'", now, userId, now, now, now, memberId);
        if (c == 0) throw ApiException.of(5009, "成员已被移除");
        access.logEvent(ledgerId, userId, "member.remove", "ledger_member", memberId,
                Map.of("status", "active"), Map.of("status", "removed"));
    }

    /** 成员主动退出账本：任意 active 成员可退出（归档账本也允许退出）；创建者须先转让。 */
    @Transactional
    public void leaveLedger(String userId, String ledgerId) {
        AccessService.LedgerCtx ctx = access.requireLedger(userId, ledgerId, false, null);
        if (ctx.owner()) throw ApiException.of(3015, "账本创建者不能退出，请先转让创建者");
        long now = Core.now();
        int c = db.update("UPDATE ledger_member SET status='removed', removed_at=?, removed_by_user_id=?, deleted_seq=?, deleted_at=?, updated_at=? "
                + "WHERE id=? AND status='active'", now, userId, now, now, now, ctx.memberId());
        if (c == 0) throw ApiException.of(5009, "你已不在该账本中");
        access.logEvent(ledgerId, userId, "member.leave", "ledger_member", ctx.memberId(),
                Map.of("status", "active"), Map.of("status", "removed"));
    }

    /** 转让创建者：仅 owner，且目标必须是本账本 active 的维护者；只改 owner_member_id，不改角色档位。 */
    @Transactional
    public Map<String, Object> transferOwner(String userId, String ledgerId, Map<String, Object> raw) {
        AccessService.LedgerCtx ctx = access.requireOwner(userId, ledgerId, true);
        Body b = Body.of(raw);
        String targetMemberId = b.optStr("targetMemberId");
        if (targetMemberId == null || targetMemberId.isBlank()) throw ApiException.of(1001, "targetMemberId 不能为空");
        Map<String, Object> target = db.queryOne("SELECT * FROM ledger_member WHERE id=? AND ledger_id=?", targetMemberId, ledgerId);
        if (target == null || !"active".equals(Rows.str(target, "status")) || Rows.lng(target, "deleted_seq", 0) > 0) {
            throw ApiException.of(4008, "成员不存在");
        }
        if (targetMemberId.equals(ctx.memberId())) throw ApiException.of(1015, "不能把创建者转让给自己");
        if (!LedgerRoleRules.isMaintainer(Rows.str(target, "role_code"))) {
            throw ApiException.of(1015, "只能把创建者转让给维护者角色的成员");
        }
        String oldOwnerId = Rows.str(ctx.ledger(), "owner_member_id");
        int c = db.update("UPDATE ledger SET owner_member_id=?, updated_at=? WHERE id=? AND owner_member_id=?",
                targetMemberId, Core.now(), ledgerId, oldOwnerId);
        if (c == 0) throw ApiException.of(5009, "转让失败，请刷新后重试");
        access.logEvent(ledgerId, userId, "member.transfer_owner", "ledger", ledgerId,
                Map.of("ownerMemberId", oldOwnerId), Map.of("ownerMemberId", targetMemberId));
        return access.ledgerView(ledgerId, userId);
    }

    /** 成员备注（仅 owner 可见的私称）：写入不记审计事件，避免在全员可见的事件里公开备注内容。 */
    @Transactional
    public Map<String, Object> putMemberRemark(String userId, String ledgerId, String memberId, Map<String, Object> raw) {
        AccessService.LedgerCtx ctx = access.requireOwner(userId, ledgerId, true);
        if (memberId.equals(ctx.memberId())) throw ApiException.of(1015, "不能给账本创建者设置备注");
        Map<String, Object> m = db.queryOne("SELECT * FROM ledger_member WHERE id=? AND ledger_id=?", memberId, ledgerId);
        if (m == null || "removed".equals(Rows.str(m, "status")) || Rows.lng(m, "deleted_seq", 0) > 0) {
            throw ApiException.of(4008, "成员不存在");
        }
        Body b = Body.of(raw);
        String remark = b.optStr("remark");
        if (remark != null) {
            remark = remark.trim();
            if (remark.isEmpty()) remark = null;
            else if (remark.length() > 20) throw ApiException.of(1004, "成员备注不能超过 20 字");
        }
        db.update("UPDATE ledger_member SET remark=?, updated_at=? WHERE id=? AND ledger_id=?",
                remark, Core.now(), memberId, ledgerId);
        return memberView(ledgerId, db.queryOne("SELECT * FROM ledger_member WHERE id=?", memberId),
                Rows.str(ctx.ledger(), "owner_member_id"), true, "archived".equals(Rows.str(ctx.ledger(), "status")));
    }

    // ---------------- 角色与权限矩阵 ----------------

    private Map<String, Object> ledgerRoleView(String ledgerId, Map<String, Object> role) {
        String roleCode = Rows.str(role, "role_code");
        List<Map<String, Object>> perms = new ArrayList<>();
        for (String perm : LedgerPermissions.SWITCHABLE) {
            Map<String, Object> rp = db.queryOne(
                    "SELECT allow FROM ledger_role_permission WHERE ledger_id=? AND role_code=? AND perm_code=?",
                    ledgerId, roleCode, perm);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("permCode", perm);
            m.put("allow", rp != null && Rows.bool(rp, "allow"));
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

    public Map<String, Object> getRoles(String userId, String ledgerId) {
        access.requireMember(userId, ledgerId);
        List<Map<String, Object>> roles = new ArrayList<>();
        for (Map<String, Object> r : db.query("SELECT * FROM ledger_role WHERE ledger_id=? ORDER BY sort_order ASC", ledgerId)) {
            roles.add(ledgerRoleView(ledgerId, r));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("roles", roles);
        return out;
    }

    @Transactional
    public Map<String, Object> putRolePermission(String userId, String ledgerId, String roleCode, String permCode, Map<String, Object> raw) {
        access.requireOwner(userId, ledgerId, true);
        Map<String, Object> role = db.queryOne("SELECT * FROM ledger_role WHERE ledger_id=? AND role_code=?", ledgerId, roleCode);
        if (role == null) throw ApiException.of(1015, "角色不存在");
        if (!LedgerPermissions.SWITCHABLE.contains(permCode)) throw ApiException.of(1016, "权限点不可在矩阵中开关");
        Body b = Body.of(raw);
        Object allowObj = b.get("allow");
        int allow;
        if (allowObj instanceof Boolean bool) allow = bool ? 1 : 0;
        else {
            Integer ai = b.optInt("allow", "allow");
            if (ai == null) throw ApiException.of(1001, "allow 不能为空");
            allow = ai;
        }
        if (allow != 0 && allow != 1) throw ApiException.of(1001, "allow 须为 0 或 1");
        if (!LedgerRoleRules.canGrantPermission(roleCode, allow == 1)) throw ApiException.of(1016, "审计者不可授予写权限");
        String beforeJson = null;
        Map<String, Object> rp = db.queryOne(
                "SELECT * FROM ledger_role_permission WHERE ledger_id=? AND role_code=? AND perm_code=?", ledgerId, roleCode, permCode);
        long now = Core.now();
        Integer before = rp == null ? 0 : Rows.integer(rp, "allow", 0);
        String targetId;
        if (rp == null) {
            targetId = Core.ulid();
            db.update("INSERT INTO ledger_role_permission(id, ledger_id, role_code, perm_code, allow, updated_by_user_id, updated_at) VALUES (?,?,?,?,?,?,?)",
                    targetId, ledgerId, roleCode, permCode, allow, userId, now);
        } else {
            targetId = Rows.str(rp, "id");
            db.update("UPDATE ledger_role_permission SET allow=?, updated_by_user_id=?, updated_at=? WHERE id=?",
                    allow, userId, now, targetId);
        }
        Map<String, Object> beforeMap = new LinkedHashMap<>();
        beforeMap.put("roleCode", roleCode);
        beforeMap.put("permCode", permCode);
        beforeMap.put("allow", before);
        Map<String, Object> afterMap = new LinkedHashMap<>();
        afterMap.put("roleCode", roleCode);
        afterMap.put("permCode", permCode);
        afterMap.put("allow", allow);
        access.logEvent(ledgerId, userId, "role.permission.write", "ledger_role_permission", targetId, beforeMap, afterMap);
        return ledgerRoleView(ledgerId, db.queryOne("SELECT * FROM ledger_role WHERE ledger_id=? AND role_code=?", ledgerId, roleCode));
    }

    // ---------------- 账本邀请 ----------------

    private Map<String, Object> inviteView(Map<String, Object> r) {
        Map<String, Object> lr = db.queryOne("SELECT role_name FROM ledger_role WHERE ledger_id=? AND role_code=?",
                Rows.str(r, "ledger_id"), Rows.str(r, "preset_role_code"));
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", Rows.str(r, "id"));
        v.put("ledgerId", Rows.str(r, "ledger_id"));
        v.put("inviteeType", Rows.str(r, "invitee_type"));
        v.put("inviteeValue", Rows.str(r, "invitee_value"));
        v.put("presetRoleCode", Rows.str(r, "preset_role_code"));
        v.put("presetRoleName", lr == null ? null : Rows.str(lr, "role_name"));
        v.put("remark", Rows.str(r, "remark"));
        v.put("status", Rows.str(r, "status"));
        v.put("expired", "pending".equals(Rows.str(r, "status")) && Rows.lng(r, "expire_at", 0) <= Core.now());
        v.put("expireAt", Rows.lng(r, "expire_at"));
        v.put("createdAt", Rows.lng(r, "created_at"));
        v.put("acceptedAt", Rows.lng(r, "accepted_at"));
        v.put("acceptedMemberId", Rows.str(r, "accepted_member_id"));
        return v;
    }

    @Transactional
    public Map<String, Object> createInvite(String userId, String ledgerId, Map<String, Object> raw) {
        access.requireOwner(userId, ledgerId, true);
        Body b = Body.of(raw);
        String type = b.optStr("inviteeType");
        String value = b.optStr("inviteeValue");
        if (type == null || !List.of("phone", "username").contains(type)) throw ApiException.of(1017, "inviteeType 非法");
        if (value == null || value.isBlank()) throw ApiException.of(1017, "inviteeValue 不能为空");
        if ("phone".equals(type)) {
            if (!AuthRules.isValidPhone(value)) throw ApiException.of(1017, "手机号格式不正确");
        } else {
            value = value.toLowerCase();
            if (!value.matches("^[a-z][a-z0-9_]{3,19}$")) throw ApiException.of(1017, "用户名格式不正确");
        }
        String presetRole = b.optStr("presetRoleCode");
        if (presetRole == null || db.count("SELECT COUNT(*) FROM ledger_role WHERE ledger_id=? AND role_code=?", ledgerId, presetRole) == 0) {
            throw ApiException.of(1015, "预设角色不存在");
        }
        Integer ttl = b.optInt("ttlHours", "ttlHours");
        if (ttl == null) ttl = 168;
        if (ttl < 1 || ttl > 720) throw ApiException.of(1001, "ttlHours 须在 1..720");
        String remark = b.optStr("remark");
        if (remark != null) {
            remark = remark.trim();
            if (remark.isEmpty()) remark = null;
            else if (remark.length() > 20) throw ApiException.of(1004, "成员备注不能超过 20 字");
        }
        Map<String, Object> existing = db.queryOne(
                "SELECT * FROM ledger_invite WHERE ledger_id=? AND invitee_type=? AND invitee_value=? AND status='pending' AND deleted_seq=0",
                ledgerId, type, value);
        if (existing != null) {
            if (Rows.lng(existing, "expire_at", 0) > Core.now()) throw ApiException.of(5002, "该被邀请人已有待处理邀请");
            db.update("UPDATE ledger_invite SET status='expired' WHERE id=?", Rows.str(existing, "id"));
        }
        String inviteeUserId = null;
        if ("phone".equals(type)) {
            inviteeUserId = db.str("SELECT user_id FROM sys_user_identity WHERE provider='phone' AND identifier=? AND allow_login=1 AND deleted_seq=0", value);
        } else {
            inviteeUserId = db.str("SELECT id FROM sys_user WHERE username=? AND deleted_seq=0", value);
        }
        long now = Core.now();
        String id = Core.ulid();
        db.update("INSERT INTO ledger_invite(id, ledger_id, invitee_type, invitee_value, invitee_user_id, preset_role_code, remark, status, expire_at, created_by_user_id, created_at) "
                        + "VALUES (?,?,?,?,?,?,?,'pending',?,?,?)",
                id, ledgerId, type, value, inviteeUserId, presetRole, remark, now + ttl * 3600_000L, userId, now);
        access.logEvent(ledgerId, userId, "member.invite", "ledger_invite", id, null,
                Map.of("inviteeType", type, "inviteeValue", value, "presetRoleCode", presetRole));
        return inviteView(db.queryOne("SELECT * FROM ledger_invite WHERE id=?", id));
    }

    public List<Map<String, Object>> listInvites(String userId, String ledgerId, String status) {
        AccessService.LedgerCtx ctx = access.requireOwner(userId, ledgerId, false);
        String st = status == null || status.isBlank() ? "all" : status;
        long now = Core.now();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : db.query(
                "SELECT * FROM ledger_invite WHERE ledger_id=? AND deleted_seq=0 ORDER BY created_at DESC", ledgerId)) {
            boolean expired = "pending".equals(Rows.str(r, "status")) && Rows.lng(r, "expire_at", 0) <= now;
            String effective = "pending".equals(Rows.str(r, "status")) && expired ? "expired" : Rows.str(r, "status");
            if (!"all".equals(st) && !st.equals(effective)) continue;
            out.add(inviteView(r));
        }
        return out;
    }

    @Transactional
    public Map<String, Object> revokeInvite(String userId, String ledgerId, String inviteId) {
        access.requireOwner(userId, ledgerId, true);
        Map<String, Object> r = db.queryOne("SELECT * FROM ledger_invite WHERE id=? AND ledger_id=? AND deleted_seq=0", inviteId, ledgerId);
        if (r == null) throw ApiException.of(4008, "邀请不存在");
        if (!"pending".equals(Rows.str(r, "status")) || Rows.lng(r, "expire_at", 0) <= Core.now()) {
            throw ApiException.of(5003, "账本邀请已失效");
        }
        int c = db.update("UPDATE ledger_invite SET status='revoked' WHERE id=? AND status='pending'", inviteId);
        if (c == 0) throw ApiException.of(5003, "账本邀请已失效");
        access.logEvent(ledgerId, userId, "member.invite.revoke", "ledger_invite", inviteId,
                Map.of("status", "pending"), Map.of("status", "revoked"));
        return inviteView(db.queryOne("SELECT * FROM ledger_invite WHERE id=?", inviteId));
    }

    private boolean inviteMatchesUser(Map<String, Object> inv, String userId) {
        String type = Rows.str(inv, "invitee_type");
        String value = Rows.str(inv, "invitee_value");
        if (userId.equals(Rows.str(inv, "invitee_user_id"))) return true;
        if ("username".equals(type)) {
            String username = db.str("SELECT username FROM sys_user WHERE id=? AND deleted_seq=0", userId);
            return username != null && username.toLowerCase().equals(value);
        }
        if ("phone".equals(type)) {
            return db.count("SELECT COUNT(*) FROM sys_user_identity WHERE user_id=? AND provider='phone' AND identifier=? AND allow_login=1 AND deleted_seq=0",
                    userId, value) > 0;
        }
        return false;
    }

    public List<Map<String, Object>> myInvites(String userId) {
        access.requireUser(userId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> inv : db.query(
                "SELECT * FROM ledger_invite WHERE status='pending' AND deleted_seq=0 AND expire_at>? ORDER BY expire_at ASC", Core.now())) {
            if (!inviteMatchesUser(inv, userId)) continue;
            String ledgerId = Rows.str(inv, "ledger_id");
            if (db.count("SELECT COUNT(*) FROM ledger_member WHERE ledger_id=? AND user_id=? AND status='active' AND deleted_seq=0",
                    ledgerId, userId) > 0) continue;
            Map<String, Object> ledger = db.queryOne("SELECT name FROM ledger WHERE id=?", ledgerId);
            if (ledger == null) continue;
            String roleCode = Rows.str(inv, "preset_role_code");
            Map<String, Object> lr = db.queryOne("SELECT role_name FROM ledger_role WHERE ledger_id=? AND role_code=?", ledgerId, roleCode);
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("id", Rows.str(inv, "id"));
            v.put("ledgerId", ledgerId);
            v.put("ledgerName", Rows.str(ledger, "name"));
            v.put("inviterName", lookupName(Rows.str(inv, "created_by_user_id")));
            v.put("presetRoleCode", roleCode);
            v.put("presetRoleName", lr == null ? null : Rows.str(lr, "role_name"));
            v.put("status", Rows.str(inv, "status"));
            v.put("expireAt", Rows.lng(inv, "expire_at"));
            v.put("createdAt", Rows.lng(inv, "created_at"));
            out.add(v);
        }
        return out;
    }

    private String lookupName(String userId) {
        Map<String, Object> u = db.queryOne("SELECT username, nickname FROM sys_user WHERE id=?", userId);
        if (u == null) return null;
        String n = Rows.str(u, "nickname");
        return n == null || n.isBlank() ? Rows.str(u, "username") : n;
    }

    @Transactional
    public Map<String, Object> acceptInvite(String userId, String inviteId) {
        access.requireUser(userId);
        Map<String, Object> inv = db.queryOne("SELECT * FROM ledger_invite WHERE id=? AND deleted_seq=0", inviteId);
        if (inv == null) throw ApiException.of(4008, "邀请不存在");
        if (!inviteMatchesUser(inv, userId)) throw ApiException.of(3014, "无权处理该条邀请");
        if (!"pending".equals(Rows.str(inv, "status")) || Rows.lng(inv, "expire_at", 0) <= Core.now()) {
            throw ApiException.of(5003, "账本邀请已失效");
        }
        String ledgerId = Rows.str(inv, "ledger_id");
        if (db.count("SELECT COUNT(*) FROM ledger_member WHERE ledger_id=? AND user_id=? AND status='active' AND deleted_seq=0",
                ledgerId, userId) > 0) {
            throw ApiException.of(5009, "已是该账本成员");
        }
        long now = Core.now();
        int c = db.update("UPDATE ledger_invite SET status='accepted', accepted_at=? WHERE id=? AND status='pending'", now, inviteId);
        if (c == 0) throw ApiException.of(5003, "账本邀请已失效");
        String memberId = Core.ulid();
        db.update("INSERT INTO ledger_member(id, ledger_id, user_id, role_code, status, joined_at, invited_by_user_id, invite_id, remark, created_at, updated_at) "
                        + "VALUES (?,?,?,?, 'active', ?, ?, ?, ?, ?, ?)",
                memberId, ledgerId, userId, Rows.str(inv, "preset_role_code"), now,
                Rows.str(inv, "created_by_user_id"), inviteId, Rows.str(inv, "remark"), now, now);
        db.update("UPDATE ledger_invite SET accepted_member_id=? WHERE id=?", memberId, inviteId);
        access.logEvent(ledgerId, userId, "member.join", "ledger_member", memberId, null,
                Map.of("roleCode", Rows.str(inv, "preset_role_code")));
        Map<String, Object> ledgerRow = db.queryOne("SELECT owner_member_id, status FROM ledger WHERE id=?", ledgerId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("member", memberView(ledgerId, db.queryOne("SELECT * FROM ledger_member WHERE id=?", memberId),
                Rows.str(ledgerRow, "owner_member_id"), false, "archived".equals(Rows.str(ledgerRow, "status"))));
        out.put("ledger", access.ledgerView(ledgerId, userId));
        return out;
    }
}
