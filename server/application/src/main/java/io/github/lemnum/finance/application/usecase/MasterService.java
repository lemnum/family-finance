package io.github.lemnum.finance.application.usecase;

import io.github.lemnum.finance.application.domain.ApiException;
import io.github.lemnum.finance.application.domain.Body;
import io.github.lemnum.finance.application.domain.Core;
import io.github.lemnum.finance.application.domain.RecordDraft;
import io.github.lemnum.finance.application.domain.Rows;
import io.github.lemnum.finance.application.port.SqlGateway;
import io.github.lemnum.finance.common.domain.Money;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 类别 / 标签 / 账户 / 资产 / 负债。 */
@Service
public class MasterService {
    private final SqlGateway db;
    private final AccessService access;
    private final RecordSupport support;
    private final LookupSupport lookup;
    private final TemplateSupport templates;

    public MasterService(SqlGateway db, AccessService access, RecordSupport support, LookupSupport lookup, TemplateSupport templates) {
        this.db = db;
        this.access = access;
        this.support = support;
        this.lookup = lookup;
        this.templates = templates;
    }

    // ================= 类别模板 =================

    public List<Map<String, Object>> listTemplates(String userId) {
        access.requireUser(userId);
        return templates.listTemplates();
    }

    public Map<String, Object> getTemplate(String userId, String templateKey) {
        access.requireUser(userId);
        return templates.getTemplate(templateKey);
    }

    // ================= 类别 =================

    private List<Map<String, Object>> categoryTree(String ledgerId, boolean includeDisabled, String rootParent) {
        List<Map<String, Object>> rows = db.query(
                "SELECT * FROM category WHERE ledger_id=? AND deleted_seq=0 ORDER BY sort_order ASC, name ASC", ledgerId);
        return buildCategoryNodes(rows, ledgerId, rootParent, includeDisabled);
    }

    private List<Map<String, Object>> buildCategoryNodes(List<Map<String, Object>> rows, String ledgerId,
                                                         String parentId, boolean includeDisabled) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            String pid = Rows.str(r, "parent_id");
            if (parentId == null ? pid != null : !parentId.equals(pid)) continue;
            if (!includeDisabled && !"active".equals(Rows.str(r, "status"))) continue;
            out.add(categoryNode(r, rows, ledgerId, includeDisabled));
        }
        out.sort(Comparator.comparingInt((Map<String, Object> n) -> ((Number) n.get("sortOrder")).intValue())
                .thenComparing(n -> String.valueOf(n.get("name"))));
        return out;
    }

    private Map<String, Object> categoryNode(Map<String, Object> r, List<Map<String, Object>> rows, String ledgerId, boolean includeDisabled) {
        Map<String, Object> n = new LinkedHashMap<>();
        n.put("id", Rows.str(r, "id"));
        n.put("direction", Rows.str(r, "direction"));
        n.put("parentId", Rows.str(r, "parent_id"));
        n.put("name", Rows.str(r, "name"));
        n.put("color", Rows.str(r, "color"));
        n.put("sortOrder", Rows.integer(r, "sort_order", 0));
        n.put("status", Rows.str(r, "status"));
        n.put("children", buildCategoryNodes(rows, ledgerId, Rows.str(r, "id"), includeDisabled));
        return n;
    }

    private Map<String, Object> singleCategoryNode(String ledgerId, String categoryId) {
        Map<String, Object> r = db.queryOne("SELECT * FROM category WHERE id=? AND ledger_id=?", categoryId, ledgerId);
        List<Map<String, Object>> rows = db.query(
                "SELECT * FROM category WHERE ledger_id=? AND deleted_seq=0 ORDER BY sort_order ASC, name ASC", ledgerId);
        return categoryNode(r, rows, ledgerId, true);
    }

    public Map<String, Object> listCategories(String userId, String ledgerId, boolean includeDisabled) {
        access.requireMember(userId, ledgerId);
        List<Map<String, Object>> income = new ArrayList<>();
        List<Map<String, Object>> expense = new ArrayList<>();
        for (Map<String, Object> n : categoryTree(ledgerId, includeDisabled, null)) {
            if ("income".equals(n.get("direction"))) income.add(n);
            else expense.add(n);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("income", income);
        out.put("expense", expense);
        return out;
    }

    @Transactional
    public Map<String, Object> createCategory(String userId, String ledgerId, Map<String, Object> raw) {
        access.requireLedger(userId, ledgerId, true, "category.write");
        Body b = Body.of(raw);
        String direction = b.optStr("direction");
        if (!"income".equals(direction) && !"expense".equals(direction)) throw ApiException.of(1005, "direction 非法");
        String name = b.optStr("name");
        if (name == null || name.isBlank()) throw ApiException.of(1001, "类别名称不能为空");
        name = name.trim();
        if (name.length() > 32) throw ApiException.of(1004, "类别名称不能超过 32 字符");
        String parentId = b.optStr("parentId");
        if (parentId != null) {
            Map<String, Object> parent = db.queryOne("SELECT * FROM category WHERE id=? AND ledger_id=? AND deleted_seq=0", parentId, ledgerId);
            if (parent == null) throw ApiException.of(1006, "父类别不存在");
            if (!direction.equals(Rows.str(parent, "direction"))) throw ApiException.of(1012, "父类别方向不一致");
            if (!"active".equals(Rows.str(parent, "status"))) throw ApiException.of(1006, "父类别已停用");
            if (lookup.categoryLevel(ledgerId, parentId) >= 3) throw ApiException.of(1012, "类别层级不能超过 3 级");
        }
        if (db.count("SELECT COUNT(*) FROM category WHERE ledger_id=? AND direction=? AND IFNULL(parent_id,'')=? AND name=? AND deleted_seq=0",
                ledgerId, direction, parentId == null ? "" : parentId, name) > 0) {
            throw ApiException.of(5002, "同级已存在同名类别");
        }
        String id = Core.ulid();
        long now = Core.now();
        String color = b.optStr("color");
        int sortOrder = b.optInt("sortOrder", "sortOrder") == null ? 0 : b.optInt("sortOrder", "sortOrder");
        db.update("INSERT INTO category(id, ledger_id, direction, parent_id, name, color, sort_order, status, created_at, updated_at) "
                        + "VALUES (?,?,?,?,?,?,?,'active',?,?)",
                id, ledgerId, direction, parentId, name, color, sortOrder, now, now);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("direction", direction);
        after.put("parentId", parentId);
        after.put("name", name);
        after.put("color", color);
        access.logEvent(ledgerId, userId, "category.create", "category", id, null, after);
        return singleCategoryNode(ledgerId, id);
    }

    @Transactional
    public Map<String, Object> patchCategory(String userId, String ledgerId, String categoryId, Map<String, Object> raw) {
        access.requireLedger(userId, ledgerId, true, "category.write");
        Map<String, Object> c = db.queryOne("SELECT * FROM category WHERE id=? AND ledger_id=? AND deleted_seq=0", categoryId, ledgerId);
        if (c == null) throw ApiException.of(4006, "类别不存在");
        Body b = Body.of(raw);
        if (b.isEmpty()) throw ApiException.of(1001, "至少修改一项");
        if (b.has("direction") && b.get("direction") != null && !String.valueOf(b.get("direction")).equals(Rows.str(c, "direction"))) {
            throw ApiException.of(1019, "类别方向不可修改");
        }
        if (b.has("parentId") && b.get("parentId") != null && !String.valueOf(b.get("parentId")).equals(Rows.str(c, "parent_id"))) {
            throw ApiException.of(1019, "父类别不可修改");
        }
        long now = Core.now();
        String name = Rows.str(c, "name");
        String color = Rows.str(c, "color");
        int sortOrder = Rows.integer(c, "sort_order", 0);
        String status = Rows.str(c, "status");
        if (b.has("name") && b.get("name") != null) {
            String newName = String.valueOf(b.get("name")).trim();
            if (newName.isEmpty()) throw ApiException.of(1001, "类别名称不能为空");
            if (newName.length() > 32) throw ApiException.of(1004, "类别名称不能超过 32 字符");
            if (!newName.equals(name)) {
                String pid = Rows.str(c, "parent_id");
                if (db.count("SELECT COUNT(*) FROM category WHERE ledger_id=? AND direction=? AND IFNULL(parent_id,'')=? AND name=? AND deleted_seq=0 AND id<>?",
                        ledgerId, Rows.str(c, "direction"), pid == null ? "" : pid, newName, categoryId) > 0) {
                    throw ApiException.of(5002, "同级已存在同名类别");
                }
                db.update("UPDATE category SET name=?, updated_at=? WHERE id=?", newName, now, categoryId);
                access.logEvent(ledgerId, userId, "category.rename", "category", categoryId,
                        Map.of("name", name), Map.of("name", newName));
                name = newName;
            }
        }
        if (b.has("color")) {
            color = b.optStr("color");
            db.update("UPDATE category SET color=?, updated_at=? WHERE id=?", color, now, categoryId);
        }
        if (b.has("sortOrder")) {
            Integer so = b.optInt("sortOrder", "sortOrder");
            sortOrder = so == null ? 0 : so;
            db.update("UPDATE category SET sort_order=?, updated_at=? WHERE id=?", sortOrder, now, categoryId);
        }
        if (b.has("status") && b.get("status") != null) {
            String ns = String.valueOf(b.get("status"));
            if (!List.of("active", "disabled").contains(ns)) throw ApiException.of(1005, "status 非法");
            if (!ns.equals(status)) {
                db.update("UPDATE category SET status=?, updated_at=? WHERE id=?", ns, now, categoryId);
                access.logEvent(ledgerId, userId, "disabled".equals(ns) ? "category.disable" : "category.enable",
                        "category", categoryId, Map.of("status", status), Map.of("status", ns));
            }
        }
        return singleCategoryNode(ledgerId, categoryId);
    }

    @Transactional
    public Map<String, Object> applyTemplate(String userId, String ledgerId, Map<String, Object> raw) {
        access.requireLedger(userId, ledgerId, true, "category.write");
        Body b = Body.of(raw);
        String templateKey = b.optStr("templateKey");
        if (templateKey == null || templateKey.isBlank()) throw ApiException.of(4011, "类别模板不存在");
        int[] counts = templates.copyTemplate(ledgerId, templateKey);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("templateKey", templateKey);
        after.put("created", counts[0]);
        after.put("skipped", counts[1]);
        access.logEvent(ledgerId, userId, "category.create", "category", null, null, after);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("created", counts[0]);
        out.put("skipped", counts[1]);
        return out;
    }

    // ================= 标签 =================

    private Map<String, Object> tagView(Map<String, Object> r) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", Rows.str(r, "id"));
        v.put("name", Rows.str(r, "name"));
        v.put("color", Rows.str(r, "color"));
        return v;
    }

    public List<Map<String, Object>> listTags(String userId, String ledgerId) {
        access.requireMember(userId, ledgerId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : db.query("SELECT * FROM tag WHERE ledger_id=? AND deleted_seq=0 ORDER BY created_at ASC", ledgerId)) {
            out.add(tagView(r));
        }
        return out;
    }

    @Transactional
    public Map<String, Object> createTag(String userId, String ledgerId, Map<String, Object> raw) {
        access.requireLedger(userId, ledgerId, true, "tag.write");
        Body b = Body.of(raw);
        String name = b.optStr("name");
        if (name == null || name.isBlank()) throw ApiException.of(1001, "标签名称不能为空");
        name = name.trim();
        if (name.length() > 24) throw ApiException.of(1004, "标签名称不能超过 24 字符");
        if (db.count("SELECT COUNT(*) FROM tag WHERE ledger_id=? AND name=? AND deleted_seq=0", ledgerId, name) > 0) {
            throw ApiException.of(5002, "标签已存在");
        }
        String id = Core.ulid();
        long now = Core.now();
        String color = b.optStr("color");
        db.update("INSERT INTO tag(id, ledger_id, name, color, created_at, updated_at) VALUES (?,?,?,?,?,?)",
                id, ledgerId, name, color, now, now);
        access.logEvent(ledgerId, userId, "tag.create", "tag", id, null, Map.of("name", name));
        return tagView(db.queryOne("SELECT * FROM tag WHERE id=?", id));
    }

    @Transactional
    public Map<String, Object> patchTag(String userId, String ledgerId, String tagId, Map<String, Object> raw) {
        access.requireLedger(userId, ledgerId, true, "tag.write");
        Map<String, Object> t = db.queryOne("SELECT * FROM tag WHERE id=? AND ledger_id=? AND deleted_seq=0", tagId, ledgerId);
        if (t == null) throw ApiException.of(4006, "标签不存在");
        Body b = Body.of(raw);
        if (b.isEmpty()) throw ApiException.of(1001, "至少修改一项");
        String name = Rows.str(t, "name");
        String color = Rows.str(t, "color");
        if (b.has("name") && b.get("name") != null) {
            String nn = String.valueOf(b.get("name")).trim();
            if (nn.isEmpty()) throw ApiException.of(1001, "标签名称不能为空");
            if (nn.length() > 24) throw ApiException.of(1004, "标签名称不能超过 24 字符");
            if (!nn.equals(name)) {
                if (db.count("SELECT COUNT(*) FROM tag WHERE ledger_id=? AND name=? AND deleted_seq=0 AND id<>?", ledgerId, nn, tagId) > 0) {
                    throw ApiException.of(5002, "标签已存在");
                }
                db.update("UPDATE tag SET name=?, updated_at=? WHERE id=?", nn, Core.now(), tagId);
                access.logEvent(ledgerId, userId, "tag.rename", "tag", tagId, Map.of("name", name), Map.of("name", nn));
                name = nn;
            }
        }
        if (b.has("color")) {
            color = b.optStr("color");
            db.update("UPDATE tag SET color=?, updated_at=? WHERE id=?", color, Core.now(), tagId);
        }
        return tagView(db.queryOne("SELECT * FROM tag WHERE id=?", tagId));
    }

    @Transactional
    public void deleteTag(String userId, String ledgerId, String tagId) {
        access.requireLedger(userId, ledgerId, true, "tag.write");
        Map<String, Object> t = db.queryOne("SELECT * FROM tag WHERE id=? AND ledger_id=? AND deleted_seq=0", tagId, ledgerId);
        if (t == null) throw ApiException.of(4006, "标签不存在");
        long now = Core.now();
        db.update("UPDATE tag SET deleted_seq=?, updated_at=? WHERE id=?", now, now, tagId);
        access.logEvent(ledgerId, userId, "tag.delete", "tag", tagId, Map.of("name", Rows.str(t, "name")), null);
    }

    // ================= 账户 =================

    private boolean hasEffectiveOpening(String ledgerId, String accountId) {
        for (Map<String, Object> r : support.effectiveRows(ledgerId)) {
            if ("opening".equals(Rows.str(r, "business_type")) && "account".equals(Rows.str(r, "opening_kind"))) {
                if (accountId.equals(Rows.str(r, "from_account_id")) || accountId.equals(Rows.str(r, "to_account_id"))) return true;
            }
        }
        return false;
    }

    public Map<String, Object> accountView(String ledgerId, Map<String, Object> a) {
        String id = Rows.str(a, "id");
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", id);
        v.put("name", Rows.str(a, "name"));
        v.put("type", Rows.str(a, "type"));
        v.put("tailNo", Rows.str(a, "tail_no"));
        v.put("currency", Rows.str(a, "currency"));
        v.put("creditLimit", Rows.lng(a, "credit_limit"));
        v.put("status", Rows.str(a, "status"));
        v.put("remark", Rows.str(a, "remark"));
        v.put("balance", support.accountBalance(ledgerId, id));
        v.put("hasOpening", "deleted".equals(Rows.str(a, "status")) ? false : hasEffectiveOpening(ledgerId, id));
        v.put("createdAt", Rows.lng(a, "created_at"));
        v.put("updatedAt", Rows.lng(a, "updated_at"));
        return v;
    }

    public List<Map<String, Object>> listAccounts(String userId, String ledgerId, String status) {
        access.requireMember(userId, ledgerId);
        String st = status == null || status.isBlank() ? null : status;
        List<Map<String, Object>> rows;
        if (st == null) {
            rows = db.query("SELECT * FROM account WHERE ledger_id=? AND deleted_seq=0 ORDER BY created_at ASC", ledgerId);
        } else {
            if (!List.of("active", "disabled", "deleted", "all").contains(st)) throw ApiException.of(1018, "status 非法");
            if ("all".equals(st)) rows = db.query("SELECT * FROM account WHERE ledger_id=? ORDER BY created_at ASC", ledgerId);
            else rows = db.query("SELECT * FROM account WHERE ledger_id=? AND status=? ORDER BY created_at ASC", ledgerId, st);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) out.add(accountView(ledgerId, r));
        return out;
    }

    private RecordDraft openingAccountDraft(String ledgerId, String userId, String accountId, Map<String, Object> account,
                                            long signedAmount, String businessDate, String remark) {
        RecordDraft d = new RecordDraft();
        d.id = Core.ulid();
        d.ledgerId = ledgerId;
        d.businessType = "opening";
        d.recordRole = "normal";
        d.logicalRecordId = Core.ulid();
        d.operationId = Core.ulid();
        d.actorUserId = userId;
        d.actorNameSnapshot = access.displayName(access.user(userId));
        d.openingKind = "account";
        d.amount = Math.abs(signedAmount);
        if (signedAmount < 0) {
            d.fromAccountId = accountId;
            d.fromAccountNameSnapshot = Rows.str(account, "name");
            d.fromAccountTailSnapshot = Rows.str(account, "tail_no");
        } else {
            d.toAccountId = accountId;
            d.toAccountNameSnapshot = Rows.str(account, "name");
            d.toAccountTailSnapshot = Rows.str(account, "tail_no");
        }
        d.businessDate = businessDate;
        d.createdAt = Core.now();
        d.remarkSnapshot = remark;
        return d;
    }

    @Transactional
    public Map<String, Object> createAccount(String userId, String ledgerId, Map<String, Object> raw) {
        AccessService.LedgerCtx ctx = access.requireLedger(userId, ledgerId, true, "account.write");
        Body b = Body.of(raw);
        String name = b.optStr("name");
        if (name == null || name.isBlank()) throw ApiException.of(1001, "账户名称不能为空");
        name = name.trim();
        if (name.length() > 32) throw ApiException.of(1004, "账户名称不能超过 32 字符");
        String type = b.optStr("type");
        if (type == null || !List.of("bank", "credit_card", "cash", "third_party", "other").contains(type)) {
            throw ApiException.of(1005, "账户类型非法");
        }
        String tailNo = b.optStr("tailNo");
        if (tailNo != null && !tailNo.matches("^\\d{4}$")) throw ApiException.of(1017, "尾号须为 4 位数字");
        String currency = b.optStr("currency");
        if (currency == null) currency = "CNY";
        if (!"CNY".equals(currency)) throw ApiException.of(1001, "V1 仅支持 CNY");
        Long creditLimit = b.optLong("creditLimit", "creditLimit");
        if (creditLimit != null) {
            if (!"credit_card".equals(type)) throw ApiException.of(1001, "仅信用卡可设置额度");
            if (creditLimit <= 0) throw ApiException.of(1001, "额度须大于 0");
        }
        String remark = b.optStr("remark");
        Core.checkLen(remark, 200, "备注");
        Long openingAmount = b.optLong("openingAmount", "openingAmount");
        String openingDate = b.optStr("openingDate");
        if (openingDate == null) openingDate = Core.todayStr();
        if (openingAmount != null && openingAmount != 0) {
            Core.requireBusinessDate(openingDate, Rows.lng(ctx.ledger(), "created_at", 0), 1003);
        }
        String id = Core.ulid();
        long now = Core.now();
        db.update("INSERT INTO account(id, ledger_id, name, type, tail_no, currency, credit_limit, status, remark, created_by_user_id, created_at, updated_at) "
                        + "VALUES (?,?,?,?,?,?,?,'active',?,?,?,?)",
                id, ledgerId, name, type, tailNo, currency, creditLimit, remark, userId, now, now);
        Map<String, Object> acc = db.queryOne("SELECT * FROM account WHERE id=?", id);
        Map<String, Object> openingRecord = null;
        if (openingAmount != null && openingAmount != 0) {
            RecordDraft d = openingAccountDraft(ledgerId, userId, id, acc, openingAmount, openingDate, "期初建账");
            openingRecord = support.recordView(support.append(ledgerId, d));
        }
        access.logEvent(ledgerId, userId, "account.create", "account", id, null,
                Map.of("name", name, "type", type));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("account", accountView(ledgerId, db.queryOne("SELECT * FROM account WHERE id=?", id)));
        out.put("openingRecord", openingRecord);
        return out;
    }

    public Map<String, Object> getAccount(String userId, String ledgerId, String accountId) {
        access.requireMember(userId, ledgerId);
        Map<String, Object> a = db.queryOne("SELECT * FROM account WHERE id=? AND ledger_id=? AND deleted_seq=0", accountId, ledgerId);
        if (a == null || "deleted".equals(Rows.str(a, "status"))) throw ApiException.of(4003, "账户不存在");
        return accountView(ledgerId, a);
    }

    @Transactional
    public Map<String, Object> patchAccount(String userId, String ledgerId, String accountId, Map<String, Object> raw) {
        access.requireLedger(userId, ledgerId, true, "account.write");
        Map<String, Object> a = db.queryOne("SELECT * FROM account WHERE id=? AND ledger_id=? AND deleted_seq=0", accountId, ledgerId);
        if (a == null || "deleted".equals(Rows.str(a, "status"))) throw ApiException.of(4003, "账户不存在");
        Body b = Body.of(raw);
        if (b.isEmpty()) throw ApiException.of(1001, "至少修改一项");
        if (b.has("type") && b.get("type") != null && !String.valueOf(b.get("type")).equals(Rows.str(a, "type"))) {
            throw ApiException.of(1019, "账户类型不可修改");
        }
        if (b.has("currency") && b.get("currency") != null && !String.valueOf(b.get("currency")).equals(Rows.str(a, "currency"))) {
            throw ApiException.of(1019, "币种不可修改");
        }
        long now = Core.now();
        Map<String, Object> before = new LinkedHashMap<>();
        Map<String, Object> after = new LinkedHashMap<>();
        if (b.has("name") && b.get("name") != null) {
            String nn = String.valueOf(b.get("name")).trim();
            if (nn.isEmpty()) throw ApiException.of(1001, "账户名称不能为空");
            if (nn.length() > 32) throw ApiException.of(1004, "账户名称不能超过 32 字符");
            db.update("UPDATE account SET name=?, updated_at=? WHERE id=?", nn, now, accountId);
            before.put("name", Rows.str(a, "name"));
            after.put("name", nn);
        }
        if (b.has("tailNo")) {
            String tn = b.optStr("tailNo");
            if (tn != null && !tn.matches("^\\d{4}$")) throw ApiException.of(1017, "尾号须为 4 位数字");
            db.update("UPDATE account SET tail_no=?, updated_at=? WHERE id=?", tn, now, accountId);
            before.put("tailNo", Rows.str(a, "tail_no"));
            after.put("tailNo", tn);
        }
        if (b.has("remark")) {
            String rem = b.optStr("remark");
            Core.checkLen(rem, 200, "备注");
            db.update("UPDATE account SET remark=?, updated_at=? WHERE id=?", rem, now, accountId);
            before.put("remark", Rows.str(a, "remark"));
            after.put("remark", rem);
        }
        if (!after.isEmpty()) access.logEvent(ledgerId, userId, "account.update", "account", accountId, before, after);
        if (b.has("creditLimit")) {
            Long cl = b.optLong("creditLimit", "creditLimit");
            if (cl != null) {
                if (!"credit_card".equals(Rows.str(a, "type"))) throw ApiException.of(1001, "仅信用卡可设置额度");
                if (cl <= 0) throw ApiException.of(1001, "额度须大于 0");
            }
            Long old = Rows.lng(a, "credit_limit");
            if (!java.util.Objects.equals(old, cl)) {
                db.update("UPDATE account SET credit_limit=?, updated_at=? WHERE id=?", cl, now, accountId);
                access.logEvent(ledgerId, userId, "account.credit_limit", "account", accountId,
                        Map.of("creditLimit", old == null ? 0 : old), Map.of("creditLimit", cl == null ? 0 : cl));
            }
        }
        if (b.has("status") && b.get("status") != null) {
            String ns = String.valueOf(b.get("status"));
            if (!List.of("active", "disabled").contains(ns)) throw ApiException.of(1005, "status 非法");
            String cur = Rows.str(a, "status");
            if (!ns.equals(cur)) {
                db.update("UPDATE account SET status=?, updated_at=? WHERE id=?", ns, now, accountId);
                access.logEvent(ledgerId, userId, "account.status", "account", accountId,
                        Map.of("status", cur), Map.of("status", ns));
            }
        }
        return accountView(ledgerId, db.queryOne("SELECT * FROM account WHERE id=?", accountId));
    }

    @Transactional
    public void deleteAccount(String userId, String ledgerId, String accountId) {
        access.requireLedger(userId, ledgerId, true, "account.write");
        Map<String, Object> a = db.queryOne("SELECT * FROM account WHERE id=? AND ledger_id=? AND deleted_seq=0", accountId, ledgerId);
        if (a == null || "deleted".equals(Rows.str(a, "status"))) throw ApiException.of(4003, "账户不存在");
        long balance = support.accountBalance(ledgerId, accountId);
        if (balance != 0) throw ApiException.of(5006, "账户余额不为 0，不能删除");
        long now = Core.now();
        db.update("UPDATE account SET status='deleted', deleted_seq=?, updated_at=? WHERE id=? AND status<>'deleted'",
                now, now, accountId);
        access.logEvent(ledgerId, userId, "account.status", "account", accountId,
                Map.of("status", Rows.str(a, "status")), Map.of("status", "deleted"));
    }

    @Transactional
    public Map<String, Object> accountOpening(String userId, String ledgerId, String accountId, Map<String, Object> raw) {
        AccessService.LedgerCtx ctx = access.requireLedger(userId, ledgerId, true, "account.write");
        Map<String, Object> a = db.queryOne("SELECT * FROM account WHERE id=? AND ledger_id=? AND deleted_seq=0", accountId, ledgerId);
        if (a == null || "deleted".equals(Rows.str(a, "status"))) throw ApiException.of(4003, "账户不存在");
        Body b = Body.of(raw);
        Long amount = b.optLong("amount", "amount");
        if (amount == null || amount == 0) throw ApiException.of(1002, "金额不能为 0");
        String date = b.optStr("businessDate");
        if (date == null) date = Core.todayStr();
        Core.requireBusinessDate(date, Rows.lng(ctx.ledger(), "created_at", 0), 1003);
        if (hasEffectiveOpening(ledgerId, accountId)) throw ApiException.of(5007, "该账户已有有效期初流水");
        RecordDraft d = openingAccountDraft(ledgerId, userId, accountId, a, amount, date, "期初建账");
        Map<String, Object> rec = support.recordView(support.append(ledgerId, d));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("account", accountView(ledgerId, db.queryOne("SELECT * FROM account WHERE id=?", accountId)));
        out.put("record", rec);
        return out;
    }

    // ================= 资产 =================

    private Map<String, Object> assetView(String ledgerId, Map<String, Object> a) {
        String id = Rows.str(a, "id");
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", id);
        v.put("name", Rows.str(a, "name"));
        v.put("assetType", Rows.str(a, "asset_type"));
        v.put("code", Rows.str(a, "code"));
        v.put("costAmount", Rows.lng(a, "cost_amount"));
        v.put("totalUnits", Rows.lng(a, "total_units"));
        v.put("unitLabel", Rows.str(a, "unit_label"));
        v.put("startDate", Rows.str(a, "start_date"));
        v.put("endDate", Rows.str(a, "end_date"));
        v.put("expectedReturn", Rows.lng(a, "expected_return"));
        v.put("status", Rows.str(a, "status"));
        v.put("accountId", Rows.str(a, "account_id"));
        v.put("excludeFromNetWorth", Rows.bool(a, "exclude_from_net_worth"));
        v.put("remark", Rows.str(a, "remark"));
        v.put("remainingUnits", support.assetRemainingUnits(ledgerId, id));
        v.put("remainingCost", support.assetRemainingCost(ledgerId, id));
        v.put("createdAt", Rows.lng(a, "created_at"));
        v.put("updatedAt", Rows.lng(a, "updated_at"));
        return v;
    }

    public List<Map<String, Object>> listAssets(String userId, String ledgerId, String assetType, String status, boolean includeDeleted) {
        AccessService.LedgerCtx ctx = access.requireLedger(userId, ledgerId, false, null);
        if (includeDeleted && !ctx.owner()) throw ApiException.of(3007, "该操作仅账本创建者可用");
        StringBuilder sql = new StringBuilder("SELECT * FROM asset WHERE ledger_id=?");
        List<Object> args = new ArrayList<>();
        args.add(ledgerId);
        if (!includeDeleted) sql.append(" AND deleted_seq=0");
        if (assetType != null && !assetType.isBlank()) {
            if (!List.of("wealth", "stock", "bond", "property", "other").contains(assetType)) throw ApiException.of(1005, "assetType 非法");
            sql.append(" AND asset_type=?");
            args.add(assetType);
        }
        if (status != null && !status.isBlank()) {
            if (!List.of("holding", "matured", "sold", "disposed").contains(status)) throw ApiException.of(1005, "status 非法");
            sql.append(" AND status=?");
            args.add(status);
        }
        List<Map<String, Object>> rows = db.query(sql.toString(), args.toArray());
        rows.sort(Comparator
                .comparingInt((Map<String, Object> r) -> "holding".equals(Rows.str(r, "status")) ? 0 : 1)
                .thenComparing(r -> Rows.str(r, "end_date"), Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(r -> Rows.lng(r, "created_at", 0)));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) out.add(assetView(ledgerId, r));
        return out;
    }

    @Transactional
    public Map<String, Object> createAsset(String userId, String ledgerId, Map<String, Object> raw) {
        AccessService.LedgerCtx ctx = access.requireLedger(userId, ledgerId, true, "asset.write");
        Body b = Body.of(raw);
        String name = b.optStr("name");
        if (name == null || name.isBlank()) throw ApiException.of(1001, "资产名称不能为空");
        name = name.trim();
        if (name.length() > 40) throw ApiException.of(1004, "资产名称不能超过 40 字符");
        String assetType = b.optStr("assetType");
        if (assetType == null || !List.of("wealth", "stock", "bond", "property", "other").contains(assetType)) {
            throw ApiException.of(1005, "assetType 非法");
        }
        Long costAmount = b.optLong("costAmount", "costAmount");
        if (costAmount == null || costAmount <= 0) throw ApiException.of(1002, "成本金额须大于 0");
        Long totalUnits = b.optLong("totalUnits", "totalUnits");
        if (totalUnits == null || totalUnits <= 0) throw ApiException.of(1011, "总笔数须大于 0");
        String unitLabel = b.optStr("unitLabel");
        if (unitLabel == null) unitLabel = "份";
        if (unitLabel.length() > 8) throw ApiException.of(1004, "单位不能超过 8 字符");
        String code = b.optStr("code");
        String startDate = b.optStr("startDate");
        String endDate = b.optStr("endDate");
        if (startDate != null) Core.parseDate(startDate, 1003, "startDate 格式非法");
        if (endDate != null) Core.parseDate(endDate, 1003, "endDate 格式非法");
        Long expectedReturn = b.optLong("expectedReturn", "expectedReturn");
        String accountId = b.optStr("accountId");
        if (accountId == null) throw ApiException.of(1020, "必须选择付款账户");
        Map<String, Object> acc = lookup.activeAccount(ledgerId, accountId);
        String businessDate = b.optStr("businessDate");
        if (businessDate == null) businessDate = Core.todayStr();
        Core.requireBusinessDate(businessDate, Rows.lng(ctx.ledger(), "created_at", 0), 1003);
        boolean exclude = Boolean.TRUE.equals(b.optBool("excludeFromNetWorth"));
        String remark = b.optStr("remark");
        Core.checkLen(remark, 200, "备注");

        String id = Core.ulid();
        long now = Core.now();
        db.update("INSERT INTO asset(id, ledger_id, name, asset_type, code, cost_amount, total_units, unit_label, start_date, end_date, expected_return, status, account_id, exclude_from_net_worth, remark, created_by_user_id, created_at, updated_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,'holding',?,?,?,?,?,?)",
                id, ledgerId, name, assetType, code, costAmount, totalUnits, unitLabel, startDate, endDate, expectedReturn,
                accountId, exclude ? 1 : 0, remark, userId, now, now);
        RecordDraft d = new RecordDraft();
        d.id = Core.ulid();
        d.ledgerId = ledgerId;
        d.businessType = "transfer";
        d.recordRole = "normal";
        d.logicalRecordId = Core.ulid();
        d.operationId = Core.ulid();
        d.actorUserId = userId;
        d.actorNameSnapshot = access.displayName(access.user(userId));
        d.fromAccountId = accountId;
        d.fromAccountNameSnapshot = Rows.str(acc, "name");
        d.fromAccountTailSnapshot = Rows.str(acc, "tail_no");
        d.assetId = id;
        d.assetNameSnapshot = name;
        d.transferKind = "account_asset";
        d.amount = costAmount;
        d.units = totalUnits;
        d.businessDate = businessDate;
        d.createdAt = now;
        d.remarkSnapshot = remark;
        Map<String, Object> rec = support.recordView(support.append(ledgerId, d));
        access.logEvent(ledgerId, userId, "asset.create", "asset", id, null,
                Map.of("name", name, "assetType", assetType, "costAmount", costAmount));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("asset", assetView(ledgerId, db.queryOne("SELECT * FROM asset WHERE id=?", id)));
        out.put("record", rec);
        return out;
    }

    public Map<String, Object> getAsset(String userId, String ledgerId, String assetId) {
        access.requireMember(userId, ledgerId);
        Map<String, Object> a = db.queryOne("SELECT * FROM asset WHERE id=? AND ledger_id=? AND deleted_seq=0", assetId, ledgerId);
        if (a == null) throw ApiException.of(4004, "资产不存在");
        return assetView(ledgerId, a);
    }

    @Transactional
    public Map<String, Object> patchAsset(String userId, String ledgerId, String assetId, Map<String, Object> raw) {
        access.requireLedger(userId, ledgerId, true, "asset.write");
        Map<String, Object> a = db.queryOne("SELECT * FROM asset WHERE id=? AND ledger_id=? AND deleted_seq=0", assetId, ledgerId);
        if (a == null) throw ApiException.of(4004, "资产不存在");
        Body b = Body.of(raw);
        if (b.isEmpty()) throw ApiException.of(1001, "至少修改一项");
        if (b.has("costAmount") && b.get("costAmount") != null && !Long.valueOf(Rows.lng(a, "cost_amount", 0)).equals(b.optLong("costAmount", "costAmount"))) {
            throw ApiException.of(1019, "成本金额不可修改");
        }
        if (b.has("totalUnits") && b.get("totalUnits") != null && !Long.valueOf(Rows.lng(a, "total_units", 0)).equals(b.optLong("totalUnits", "totalUnits"))) {
            throw ApiException.of(1019, "总笔数不可修改");
        }
        if (b.has("accountId") && b.get("accountId") != null && !String.valueOf(b.get("accountId")).equals(Rows.str(a, "account_id"))) {
            throw ApiException.of(1019, "付款账户不可修改");
        }
        long now = Core.now();
        Map<String, Object> before = new LinkedHashMap<>();
        Map<String, Object> after = new LinkedHashMap<>();
        if (b.has("name") && b.get("name") != null) {
            String nn = String.valueOf(b.get("name")).trim();
            if (nn.isEmpty()) throw ApiException.of(1001, "资产名称不能为空");
            if (nn.length() > 40) throw ApiException.of(1004, "资产名称不能超过 40 字符");
            db.update("UPDATE asset SET name=?, updated_at=? WHERE id=?", nn, now, assetId);
            before.put("name", Rows.str(a, "name"));
            after.put("name", nn);
        }
        for (String f : List.of("code", "startDate", "endDate", "remark")) {
            if (!b.has(f)) continue;
            String v = b.optStr(f);
            if ("startDate".equals(f) || "endDate".equals(f)) {
                if (v != null) Core.parseDate(v, 1003, f + " 格式非法");
            }
            if ("remark".equals(f)) Core.checkLen(v, 200, "备注");
            String col = switch (f) {
                case "startDate" -> "start_date";
                case "endDate" -> "end_date";
                default -> f;
            };
            db.update("UPDATE asset SET " + col + "=?, updated_at=? WHERE id=?", v, now, assetId);
            before.put(f, "***".equals(f) ? "" : Rows.str(a, col));
            after.put(f, v);
        }
        if (b.has("expectedReturn")) {
            Long er = b.optLong("expectedReturn", "expectedReturn");
            db.update("UPDATE asset SET expected_return=?, updated_at=? WHERE id=?", er, now, assetId);
            before.put("expectedReturn", Rows.lng(a, "expected_return"));
            after.put("expectedReturn", er);
        }
        if (b.has("excludeFromNetWorth")) {
            boolean cur = Rows.bool(a, "exclude_from_net_worth");
            boolean ne = Boolean.TRUE.equals(b.optBool("excludeFromNetWorth"));
            if (cur != ne) {
                db.update("UPDATE asset SET exclude_from_net_worth=?, updated_at=? WHERE id=?", ne ? 1 : 0, now, assetId);
                access.logEvent(ledgerId, userId, "asset.update", "asset", assetId,
                        Map.of("excludeFromNetWorth", cur), Map.of("excludeFromNetWorth", ne));
            }
        }
        if (b.has("status") && b.get("status") != null) {
            String ns = String.valueOf(b.get("status"));
            String cur = Rows.str(a, "status");
            if (!ns.equals(cur)) {
                boolean ok = false;
                if ("holding".equals(cur) && ("matured".equals(ns) || "disposed".equals(ns))) ok = true;
                if ("matured".equals(cur) && ("disposed".equals(ns) || "sold".equals(ns))) ok = true;
                if (!ok) throw ApiException.of(5008, "资产状态不允许该变更");
                if ("sold".equals(ns)) {
                    long rem = support.assetRemainingUnits(ledgerId, assetId);
                    if (rem != 0) throw ApiException.of(5008, "资产尚有剩余笔数，不能置为已卖出");
                }
                db.update("UPDATE asset SET status=?, updated_at=? WHERE id=?", ns, now, assetId);
                access.logEvent(ledgerId, userId, "asset.update", "asset", assetId,
                        Map.of("status", cur), Map.of("status", ns));
            }
        }
        if (!after.isEmpty()) access.logEvent(ledgerId, userId, "asset.update", "asset", assetId, before, after);
        return assetView(ledgerId, db.queryOne("SELECT * FROM asset WHERE id=?", assetId));
    }

    @Transactional
    public Map<String, Object> extractAsset(String userId, String ledgerId, String assetId, Map<String, Object> raw) {
        AccessService.LedgerCtx ctx = access.requireLedger(userId, ledgerId, true, "asset.write");
        Map<String, Object> a = db.queryOne("SELECT * FROM asset WHERE id=? AND ledger_id=? AND deleted_seq=0", assetId, ledgerId);
        if (a == null) throw ApiException.of(4004, "资产不存在");
        if (!"holding".equals(Rows.str(a, "status"))) throw ApiException.of(5008, "资产已无剩余笔数或已结束");
        Body b = Body.of(raw);
        Long units = b.optLong("units", "units");
        if (units == null || units <= 0) throw ApiException.of(1011, "提取笔数须大于 0");
        Long received = b.optLong("receivedAmount", "receivedAmount");
        if (received == null) throw ApiException.of(1001, "receivedAmount 不能为空");
        if (received < 0) throw ApiException.of(1002, "到账金额不能为负");
        String businessDate = b.optStr("businessDate");
        if (businessDate == null) businessDate = Core.todayStr();
        Core.requireBusinessDate(businessDate, Rows.lng(ctx.ledger(), "created_at", 0), 1003);
        String remark = b.optStr("remark");
        Core.checkLen(remark, 200, "备注");
        long remainingUnits = support.assetRemainingUnits(ledgerId, assetId);
        long remainingCost = support.assetRemainingCost(ledgerId, assetId);
        if (units > remainingUnits) throw ApiException.of(1011, "提取笔数超过剩余笔数");
        long costAmount = Rows.lng(a, "cost_amount", 0);
        long totalUnits = Rows.lng(a, "total_units", 0);
        long cost = (units == remainingUnits
                ? Money.of(remainingCost)
                : Money.of(costAmount).multiply(units).divideHalfUp(totalUnits)).getCents();
        if (cost > remainingCost) cost = remainingCost;
        if (cost <= 0) throw ApiException.of(1011, "提取成本必须大于 0");
        String receivId = b.optStr("accountId");
        if (receivId == null) receivId = Rows.str(a, "account_id");
        if (receivId == null) throw ApiException.of(1020, "必须选择收款账户");
        Map<String, Object> receiving = lookup.activeAccount(ledgerId, receivId);
        String diffCategoryId = b.optStr("diffCategoryId");
        long diff = received - cost;
        Map<String, Object> cat = null;
        if (diffCategoryId != null) {
            cat = lookup.category(ledgerId, diffCategoryId, true);
            String need = diff >= 0 ? "income" : "expense";
            if (!need.equals(Rows.str(cat, "direction"))) throw ApiException.of(1012, "类别方向与差额记录不符");
        }

        String opId = Core.ulid();
        long now = Core.now();
        String actorName = access.displayName(access.user(userId));

        RecordDraft transfer = new RecordDraft();
        transfer.id = Core.ulid();
        transfer.ledgerId = ledgerId;
        transfer.businessType = "transfer";
        transfer.recordRole = "normal";
        transfer.logicalRecordId = Core.ulid();
        transfer.operationId = opId;
        transfer.actorUserId = userId;
        transfer.actorNameSnapshot = actorName;
        transfer.toAccountId = receivId;
        transfer.toAccountNameSnapshot = Rows.str(receiving, "name");
        transfer.toAccountTailSnapshot = Rows.str(receiving, "tail_no");
        transfer.assetId = assetId;
        transfer.assetNameSnapshot = Rows.str(a, "name");
        transfer.transferKind = "asset_account";
        transfer.amount = cost;
        transfer.units = units;
        transfer.businessDate = businessDate;
        transfer.createdAt = now;
        transfer.remarkSnapshot = remark;
        Map<String, Object> transferRow = support.append(ledgerId, transfer);

        Map<String, Object> diffRecord = null;
        if (diff != 0) {
            RecordDraft dd = new RecordDraft();
            dd.id = Core.ulid();
            dd.ledgerId = ledgerId;
            dd.businessType = diff > 0 ? "income" : "expense";
            dd.recordRole = "normal";
            dd.logicalRecordId = Core.ulid();
            dd.operationId = opId;
            dd.actorUserId = userId;
            dd.actorNameSnapshot = actorName;
            dd.assetId = assetId;
            dd.assetNameSnapshot = Rows.str(a, "name");
            dd.amount = Math.abs(diff);
            dd.businessDate = businessDate;
            dd.createdAt = now;
            if (diff > 0) {
                dd.toAccountId = receivId;
                dd.toAccountNameSnapshot = Rows.str(receiving, "name");
                dd.toAccountTailSnapshot = Rows.str(receiving, "tail_no");
                dd.remarkSnapshot = "投资收益";
            } else {
                dd.fromAccountId = receivId;
                dd.fromAccountNameSnapshot = Rows.str(receiving, "name");
                dd.fromAccountTailSnapshot = Rows.str(receiving, "tail_no");
                dd.remarkSnapshot = "投资亏损";
                dd.specialFlag = "investment_loss";
            }
            if (cat != null) {
                dd.categoryId = diffCategoryId;
                dd.categoryNameSnapshot = Rows.str(cat, "name");
                dd.categoryPathSnapshot = lookup.categoryPath(ledgerId, diffCategoryId);
            }
            diffRecord = support.recordView(support.append(ledgerId, dd));
        }
        boolean cleared = remainingUnits - units == 0;
        if (cleared) {
            db.update("UPDATE asset SET status='sold', updated_at=? WHERE id=?", now, assetId);
            access.logEvent(ledgerId, userId, "asset.update", "asset", assetId,
                    Map.of("status", "holding"), Map.of("status", "sold"));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("asset", assetView(ledgerId, db.queryOne("SELECT * FROM asset WHERE id=?", assetId)));
        out.put("transferRecord", support.recordView(transferRow));
        out.put("diffRecord", diffRecord);
        return out;
    }

    // ================= 负债 =================

    private Map<String, Object> liabilityView(String ledgerId, Map<String, Object> l) {
        String id = Rows.str(l, "id");
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", id);
        v.put("name", Rows.str(l, "name"));
        v.put("liabilityType", Rows.str(l, "liability_type"));
        v.put("initialPrincipal", Rows.lng(l, "initial_principal"));
        v.put("remainingPrincipal", support.liabilityRemainingPrincipal(ledgerId, id));
        v.put("accountId", Rows.str(l, "account_id"));
        v.put("ownerUserId", Rows.str(l, "owner_user_id"));
        v.put("startDate", Rows.str(l, "start_date"));
        v.put("endDate", Rows.str(l, "end_date"));
        v.put("status", Rows.str(l, "status"));
        v.put("remark", Rows.str(l, "remark"));
        v.put("createdAt", Rows.lng(l, "created_at"));
        v.put("updatedAt", Rows.lng(l, "updated_at"));
        return v;
    }

    public List<Map<String, Object>> listLiabilities(String userId, String ledgerId, String status) {
        access.requireMember(userId, ledgerId);
        List<Map<String, Object>> rows;
        if (status != null && !status.isBlank()) {
            if (!List.of("active", "settled").contains(status)) throw ApiException.of(1018, "status 非法");
            rows = db.query("SELECT * FROM liability WHERE ledger_id=? AND status=? AND deleted_seq=0 ORDER BY created_at ASC", ledgerId, status);
        } else {
            rows = db.query("SELECT * FROM liability WHERE ledger_id=? AND deleted_seq=0 ORDER BY created_at ASC", ledgerId);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) out.add(liabilityView(ledgerId, r));
        return out;
    }

    @Transactional
    public Map<String, Object> createLiability(String userId, String ledgerId, Map<String, Object> raw) {
        AccessService.LedgerCtx ctx = access.requireLedger(userId, ledgerId, true, "liability.write");
        Body b = Body.of(raw);
        String name = b.optStr("name");
        if (name == null || name.isBlank()) throw ApiException.of(1001, "负债名称不能为空");
        name = name.trim();
        if (name.length() > 32) throw ApiException.of(1004, "负债名称不能超过 32 字符");
        String liabilityType = b.optStr("liabilityType");
        if (liabilityType == null || !List.of("mortgage", "car_loan", "credit_loan", "other").contains(liabilityType)) {
            throw ApiException.of(1005, "liabilityType 非法");
        }
        Long principal = b.optLong("principal", "principal");
        if (principal == null || principal <= 0) throw ApiException.of(1002, "本金须大于 0");
        String mode = b.optStr("mode");
        if (!"opening".equals(mode) && !"borrow".equals(mode)) throw ApiException.of(1005, "mode 非法");
        String businessDate = b.optStr("businessDate");
        if (businessDate == null) businessDate = Core.todayStr();
        Core.requireBusinessDate(businessDate, Rows.lng(ctx.ledger(), "created_at", 0), 1003);
        String accountId = b.optStr("accountId");
        String ownerUserId = b.optStr("ownerUserId");
        if (ownerUserId != null) lookup.memberUser(ledgerId, ownerUserId);
        String startDate = b.optStr("startDate");
        String endDate = b.optStr("endDate");
        if (startDate != null) Core.parseDate(startDate, 1003, "startDate 格式非法");
        if (endDate != null) Core.parseDate(endDate, 1003, "endDate 格式非法");
        String remark = b.optStr("remark");
        Core.checkLen(remark, 200, "备注");

        Map<String, Object> acc = null;
        if ("borrow".equals(mode)) {
            if (accountId == null) throw ApiException.of(1020, "借入必须填写放款账户");
            acc = lookup.activeAccount(ledgerId, accountId);
        }
        String id = Core.ulid();
        long now = Core.now();
        db.update("INSERT INTO liability(id, ledger_id, name, liability_type, initial_principal, account_id, owner_user_id, start_date, end_date, status, remark, created_by_user_id, created_at, updated_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,'active',?,?,?,?)",
                id, ledgerId, name, liabilityType, principal, accountId, ownerUserId, startDate, endDate, remark, userId, now, now);

        RecordDraft d = new RecordDraft();
        d.id = Core.ulid();
        d.ledgerId = ledgerId;
        d.recordRole = "normal";
        d.logicalRecordId = Core.ulid();
        d.operationId = Core.ulid();
        d.actorUserId = userId;
        d.actorNameSnapshot = access.displayName(access.user(userId));
        d.liabilityId = id;
        d.liabilityNameSnapshot = name;
        d.amount = principal;
        d.businessDate = businessDate;
        d.createdAt = now;
        d.remarkSnapshot = remark;
        if ("opening".equals(mode)) {
            d.businessType = "opening";
            d.openingKind = "liability";
        } else {
            d.businessType = "transfer";
            d.transferKind = "external_in";
            d.toAccountId = accountId;
            d.toAccountNameSnapshot = Rows.str(acc, "name");
            d.toAccountTailSnapshot = Rows.str(acc, "tail_no");
        }
        Map<String, Object> rec = support.recordView(support.append(ledgerId, d));
        access.logEvent(ledgerId, userId, "liability.create", "liability", id, null,
                Map.of("name", name, "liabilityType", liabilityType, "principal", principal));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("liability", liabilityView(ledgerId, db.queryOne("SELECT * FROM liability WHERE id=?", id)));
        out.put("record", rec);
        return out;
    }

    public Map<String, Object> getLiability(String userId, String ledgerId, String liabilityId) {
        access.requireMember(userId, ledgerId);
        Map<String, Object> l = db.queryOne("SELECT * FROM liability WHERE id=? AND ledger_id=? AND deleted_seq=0", liabilityId, ledgerId);
        if (l == null) throw ApiException.of(4005, "负债不存在");
        return liabilityView(ledgerId, l);
    }

    @Transactional
    public Map<String, Object> patchLiability(String userId, String ledgerId, String liabilityId, Map<String, Object> raw) {
        access.requireLedger(userId, ledgerId, true, "liability.write");
        Map<String, Object> l = db.queryOne("SELECT * FROM liability WHERE id=? AND ledger_id=? AND deleted_seq=0", liabilityId, ledgerId);
        if (l == null) throw ApiException.of(4005, "负债不存在");
        Body b = Body.of(raw);
        if (b.isEmpty()) throw ApiException.of(1001, "至少修改一项");
        if (b.has("principal") && b.get("principal") != null) throw ApiException.of(1019, "本金不可修改");
        if (b.has("initialPrincipal") && b.get("initialPrincipal") != null) throw ApiException.of(1019, "初始本金不可修改");
        if (b.has("status") && b.get("status") != null && !String.valueOf(b.get("status")).equals(Rows.str(l, "status"))) {
            throw ApiException.of(1019, "负债状态不可手动修改");
        }
        long now = Core.now();
        Map<String, Object> before = new LinkedHashMap<>();
        Map<String, Object> after = new LinkedHashMap<>();
        if (b.has("name") && b.get("name") != null) {
            String nn = String.valueOf(b.get("name")).trim();
            if (nn.isEmpty()) throw ApiException.of(1001, "负债名称不能为空");
            if (nn.length() > 32) throw ApiException.of(1004, "负债名称不能超过 32 字符");
            db.update("UPDATE liability SET name=?, updated_at=? WHERE id=?", nn, now, liabilityId);
            before.put("name", Rows.str(l, "name"));
            after.put("name", nn);
        }
        if (b.has("liabilityType") && b.get("liabilityType") != null) {
            String lt = String.valueOf(b.get("liabilityType"));
            if (!List.of("mortgage", "car_loan", "credit_loan", "other").contains(lt)) throw ApiException.of(1005, "liabilityType 非法");
            db.update("UPDATE liability SET liability_type=?, updated_at=? WHERE id=?", lt, now, liabilityId);
            before.put("liabilityType", Rows.str(l, "liability_type"));
            after.put("liabilityType", lt);
        }
        if (b.has("accountId")) {
            String aid = b.optStr("accountId");
            if (aid != null) lookup.activeAccount(ledgerId, aid);
            db.update("UPDATE liability SET account_id=?, updated_at=? WHERE id=?", aid, now, liabilityId);
        }
        if (b.has("ownerUserId")) {
            String oid = b.optStr("ownerUserId");
            if (oid != null) lookup.memberUser(ledgerId, oid);
            db.update("UPDATE liability SET owner_user_id=?, updated_at=? WHERE id=?", oid, now, liabilityId);
        }
        for (String f : List.of("startDate", "endDate", "remark")) {
            if (!b.has(f)) continue;
            String v = b.optStr(f);
            if (("startDate".equals(f) || "endDate".equals(f)) && v != null) Core.parseDate(v, 1003, f + " 格式非法");
            if ("remark".equals(f)) Core.checkLen(v, 200, "备注");
            String col = switch (f) {
                case "startDate" -> "start_date";
                case "endDate" -> "end_date";
                default -> f;
            };
            db.update("UPDATE liability SET " + col + "=?, updated_at=? WHERE id=?", v, now, liabilityId);
            before.put(f, Rows.str(l, col));
            after.put(f, v);
        }
        if (!after.isEmpty()) access.logEvent(ledgerId, userId, "liability.update", "liability", liabilityId, before, after);
        return liabilityView(ledgerId, db.queryOne("SELECT * FROM liability WHERE id=?", liabilityId));
    }
}
