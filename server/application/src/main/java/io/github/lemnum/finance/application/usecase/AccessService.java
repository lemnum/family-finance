package io.github.lemnum.finance.application.usecase;

import io.github.lemnum.finance.application.domain.ApiException;
import io.github.lemnum.finance.application.domain.Body;
import io.github.lemnum.finance.application.domain.Core;
import io.github.lemnum.finance.application.domain.JsonUtil;
import io.github.lemnum.finance.application.domain.Rows;
import io.github.lemnum.finance.application.domain.Security;
import io.github.lemnum.finance.application.port.SqlGateway;
import io.github.lemnum.finance.common.domain.LedgerPermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 两层鉴权（系统维度 / 账本维度互不继承）与当前用户视图。 */
@Service
public class AccessService {
    private final SqlGateway db;

    public AccessService(SqlGateway db) {
        this.db = db;
    }

    // ---------------- 用户与视图 ----------------

    public Map<String, Object> user(String userId) {
        return db.queryOne("SELECT * FROM sys_user WHERE id=? AND deleted_seq=0", userId);
    }

    public Map<String, Object> requireUser(String userId) {
        Map<String, Object> u = user(userId);
        if (u == null) throw ApiException.of(4009, "用户不存在");
        return u;
    }

    public String displayName(Map<String, Object> userRow) {
        if (userRow == null) return "";
        String nick = Rows.str(userRow, "nickname");
        if (nick != null && !nick.isBlank()) return nick;
        return Rows.str(userRow, "username");
    }

    public List<String> roleCodes(String userId) {
        List<Map<String, Object>> rows = db.query(
                "SELECT r.role_code FROM sys_user_role ur JOIN sys_role r ON r.id=ur.role_id "
                        + "WHERE ur.user_id=? AND ur.deleted_seq=0 AND r.deleted_seq=0 ORDER BY r.role_code",
                userId);
        List<String> out = new ArrayList<>();
        for (Map<String, Object> r : rows) out.add(Rows.str(r, "role_code"));
        return out;
    }

    public List<String> systemPermissions(String userId) {
        Set<String> out = new LinkedHashSet<>();
        Map<String, Object> superRow = db.queryOne(
                "SELECT COUNT(*) c FROM sys_user_role ur JOIN sys_role r ON r.id=ur.role_id "
                        + "WHERE ur.user_id=? AND ur.deleted_seq=0 AND r.deleted_seq=0 AND r.is_super=1",
                userId);
        if (Rows.lng(superRow, "c", 0) > 0) {
            for (Map<String, Object> p : db.query(
                    "SELECT perm_code FROM sys_permission WHERE scope='system' ORDER BY sort_no, perm_code")) {
                out.add(Rows.str(p, "perm_code"));
            }
            return new ArrayList<>(out);
        }
        List<Map<String, Object>> rows = db.query(
                "SELECT DISTINCT p.perm_code FROM sys_user_role ur "
                        + "JOIN sys_role_permission rp ON rp.role_id=ur.role_id AND rp.deleted_seq=0 "
                        + "JOIN sys_permission p ON p.id=rp.perm_id AND p.scope='system' "
                        + "WHERE ur.user_id=? AND ur.deleted_seq=0 ORDER BY p.sort_no",
                userId);
        for (Map<String, Object> r : rows) out.add(Rows.str(r, "perm_code"));
        return new ArrayList<>(out);
    }

    public boolean isAdmin(String userId) {
        return Rows.lng(db.queryOne(
                "SELECT COUNT(*) c FROM sys_user_role ur JOIN sys_role r ON r.id=ur.role_id "
                        + "WHERE ur.user_id=? AND ur.deleted_seq=0 AND r.deleted_seq=0 AND r.role_code='ROLE_ADMIN'",
                userId), "c", 0) > 0;
    }

    public Map<String, Object> meView(String userId) {
        Map<String, Object> u = requireUser(userId);
        List<String> roles = roleCodes(userId);
        List<Map<String, Object>> identities = new ArrayList<>();
        for (Map<String, Object> idRow : db.query(
                "SELECT provider, verified, allow_login FROM sys_user_identity WHERE user_id=? AND deleted_seq=0 ORDER BY provider",
                userId)) {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("provider", Rows.str(idRow, "provider"));
            v.put("verified", Rows.bool(idRow, "verified"));
            v.put("allowLogin", Rows.bool(idRow, "allow_login"));
            identities.add(v);
        }
        boolean hasPassword = db.count(
                "SELECT COUNT(*) FROM sys_user_identity WHERE user_id=? AND provider='password' AND deleted_seq=0",
                userId) > 0;
        Map<String, Object> pref = db.queryOne("SELECT * FROM user_pref WHERE user_id=?", userId);
        Map<String, Object> prefs = new LinkedHashMap<>();
        prefs.put("openReversalChainOnTap", Rows.bool(pref, "open_reversal_chain_on_tap"));
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", userId);
        v.put("username", Rows.str(u, "username"));
        v.put("nickname", Rows.str(u, "nickname"));
        v.put("status", Rows.str(u, "status"));
        v.put("registerSource", Rows.str(u, "register_source"));
        v.put("roles", roles);
        boolean admin = roles.contains("ROLE_ADMIN");
        v.put("isAdmin", admin);
        v.put("systemPermissions", systemPermissions(userId));
        v.put("hasPassword", hasPassword);
        v.put("identities", identities);
        v.put("prefs", prefs);
        v.put("createdAt", Rows.lng(u, "registered_at"));
        v.put("activatedAt", Rows.lng(u, "activated_at"));
        return v;
    }

    // ---------------- 系统维度 ----------------

    public void requireSystem(String userId, String permCode) {
        List<String> perms = systemPermissions(userId);
        if (!perms.contains(permCode)) {
            throw ApiException.of(3001, "当前账号没有该操作的权限");
        }
    }

    // ---------------- 账本维度 ----------------

    public LedgerCtx requireLedger(String userId, String ledgerId, boolean write, String permCode) {
        Map<String, Object> ledger = db.queryOne("SELECT * FROM ledger WHERE id=?", ledgerId);
        Map<String, Object> member = ledger == null ? null : db.queryOne(
                "SELECT * FROM ledger_member WHERE ledger_id=? AND user_id=? AND status='active' AND deleted_seq=0",
                ledgerId, userId);
        if (ledger == null || member == null) {
            throw ApiException.of(4001, "账本不存在或不可访问");
        }
        if (write && "archived".equals(Rows.str(ledger, "status"))) {
            throw ApiException.of(3008, "账本已归档，只读不可写");
        }
        boolean owner = member.get("id").equals(ledger.get("owner_member_id"));
        if (permCode != null && !owner) {
            boolean allow = db.count(
                    "SELECT COUNT(*) FROM ledger_role_permission WHERE ledger_id=? AND role_code=? AND perm_code=? AND allow=1",
                    ledgerId, Rows.str(member, "role_code"), permCode) > 0;
            if (!allow) {
                boolean ownerOnly = LedgerPermissions.OWNER_ONLY.contains(permCode);
                throw ApiException.of(ownerOnly ? 3007 : 3006,
                        ownerOnly ? "该操作仅账本创建者可用" : "当前账号没有该操作的权限");
            }
        }
        return new LedgerCtx(ledger, member, owner);
    }

    public LedgerCtx requireOwner(String userId, String ledgerId, boolean write) {
        Map<String, Object> ledger = db.queryOne("SELECT * FROM ledger WHERE id=?", ledgerId);
        Map<String, Object> member = ledger == null ? null : db.queryOne(
                "SELECT * FROM ledger_member WHERE ledger_id=? AND user_id=? AND status='active' AND deleted_seq=0",
                ledgerId, userId);
        if (ledger == null || member == null) throw ApiException.of(4001, "账本不存在或不可访问");
        if (write && "archived".equals(Rows.str(ledger, "status"))) throw ApiException.of(3008, "账本已归档，只读不可写");
        if (!member.get("id").equals(ledger.get("owner_member_id"))) {
            throw ApiException.of(3007, "该操作仅账本创建者可用");
        }
        return new LedgerCtx(ledger, member, true);
    }

    public void requireMember(String userId, String ledgerId) {
        requireLedger(userId, ledgerId, false, null);
    }

    public List<String> memberPermissions(String ledgerId, Map<String, Object> ledger, Map<String, Object> member) {
        boolean owner = member.get("id").equals(ledger.get("owner_member_id"));
        List<String> out = new ArrayList<>();
        if (owner) {
            out.addAll(LedgerPermissions.SWITCHABLE);
            out.addAll(LedgerPermissions.OWNER_ONLY);
            return out;
        }
        for (Map<String, Object> r : db.query(
                "SELECT perm_code FROM ledger_role_permission WHERE ledger_id=? AND role_code=? AND allow=1",
                ledgerId, Rows.str(member, "role_code"))) {
            out.add(Rows.str(r, "perm_code"));
        }
        return out;
    }

    public Map<String, Object> ledgerView(String ledgerId, String userId) {
        Map<String, Object> ledger = db.queryOne("SELECT * FROM ledger WHERE id=?", ledgerId);
        Map<String, Object> member = db.queryOne(
                "SELECT * FROM ledger_member WHERE ledger_id=? AND user_id=? AND status='active' AND deleted_seq=0",
                ledgerId, userId);
        if (ledger == null || member == null) throw ApiException.of(4001, "账本不存在或不可访问");
        boolean owner = member.get("id").equals(ledger.get("owner_member_id"));
        String roleCode = Rows.str(member, "role_code");
        Map<String, Object> roleRow = db.queryOne(
                "SELECT role_name FROM ledger_role WHERE ledger_id=? AND role_code=?", ledgerId, roleCode);
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", ledgerId);
        v.put("name", Rows.str(ledger, "name"));
        v.put("currency", Rows.str(ledger, "currency"));
        v.put("status", Rows.str(ledger, "status"));
        v.put("archivedAt", Rows.lng(ledger, "archived_at"));
        v.put("createdAt", Rows.lng(ledger, "created_at"));
        v.put("updatedAt", Rows.lng(ledger, "updated_at"));
        v.put("ownerMemberId", Rows.str(ledger, "owner_member_id"));
        v.put("createdByUserId", Rows.str(ledger, "created_by_user_id"));
        v.put("memberCount", db.count(
                "SELECT COUNT(*) FROM ledger_member WHERE ledger_id=? AND status='active' AND deleted_seq=0", ledgerId));
        v.put("myRoleCode", roleCode);
        v.put("isOwner", owner);
        v.put("permissions", memberPermissions(ledgerId, ledger, member));
        return v;
    }

    public void logEvent(String ledgerId, String actorUserId, String action, String targetType, String targetId,
                         Object before, Object after) {
        Map<String, Object> user = user(actorUserId);
        db.update("INSERT INTO ledger_event(id, ledger_id, actor_user_id, actor_name_snapshot, action, target_type, "
                        + "target_id, before_json, after_json, created_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
                Core.ulid(), ledgerId, actorUserId, displayName(user), action, targetType, targetId,
                before == null ? null : JsonUtil.stringify(before),
                after == null ? null : JsonUtil.stringify(after), Core.now());
    }

    public void adminLog(String operatorUserId, String targetType, String targetId, String action,
                         Object before, Object after) {
        db.update("INSERT INTO sys_admin_log(id, operator_user_id, target_type, target_id, action, before_json, after_json, request_id, created_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?)",
                Core.ulid(), operatorUserId, targetType, targetId, action,
                before == null ? null : JsonUtil.stringify(before),
                after == null ? null : JsonUtil.stringify(after), null, Core.now());
    }

    public record LedgerCtx(Map<String, Object> ledger, Map<String, Object> member, boolean owner) {
        public String ledgerId() {
            return Rows.str(ledger, "id");
        }

        public String memberId() {
            return Rows.str(member, "id");
        }
    }
}
