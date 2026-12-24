package io.github.lemnum.finance.application.usecase;

import io.github.lemnum.finance.application.domain.ApiException;
import io.github.lemnum.finance.application.domain.Body;
import io.github.lemnum.finance.application.domain.Core;
import io.github.lemnum.finance.application.domain.JsonUtil;
import io.github.lemnum.finance.application.domain.RecordDraft;
import io.github.lemnum.finance.application.domain.Rows;
import io.github.lemnum.finance.application.port.SqlGateway;
import io.github.lemnum.finance.common.domain.BudgetPeriod;
import io.github.lemnum.finance.common.domain.BusinessDate;
import io.github.lemnum.finance.common.domain.Limits;
import io.github.lemnum.finance.common.domain.LoanRules;
import io.github.lemnum.finance.common.domain.PlanCycle;
import io.github.lemnum.finance.common.domain.PlanPeriod;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 长期计划（系列头）/ 按期预设 / 唯一待办 / 预算。 */
@Service
public class PlanService {
    private static final List<String> CLEARABLE = PlanCycle.CLEARABLE_PRESET_FIELDS;
    private final SqlGateway db;
    private final AccessService access;
    private final RecordSupport support;
    private final LookupSupport lookup;

    public PlanService(SqlGateway db, AccessService access, RecordSupport support, LookupSupport lookup) {
        this.db = db;
        this.access = access;
        this.support = support;
        this.lookup = lookup;
    }

    // ================= 计划 =================

    private Map<String, Object> planRow(String ledgerId, String planId) {
        Map<String, Object> p = db.queryOne("SELECT * FROM plan WHERE id=? AND ledger_id=? AND deleted_seq=0", planId, ledgerId);
        if (p == null) throw ApiException.of(4007, "计划不存在");
        return p;
    }

    private Map<String, Object> activePending(String planId) {
        return db.queryOne("SELECT * FROM pending WHERE plan_id=? AND status IN ('pending','frozen') AND deleted_seq=0", planId);
    }

    public Map<String, Object> pendingView(Map<String, Object> p) {
        String ledgerId = Rows.str(p, "ledger_id");
        Map<String, Object> plan = db.queryOne("SELECT name FROM plan WHERE id=?", Rows.str(p, "plan_id"));
        String catName = null, path = null;
        if (Rows.str(p, "category_id") != null) {
            Map<String, Object> c = db.queryOne("SELECT name FROM category WHERE id=?", Rows.str(p, "category_id"));
            catName = Rows.str(c, "name");
            path = lookup.categoryPath(ledgerId, Rows.str(p, "category_id"));
        }
        String accName = null;
        if (Rows.str(p, "account_id") != null) {
            Map<String, Object> a = db.queryOne("SELECT name FROM account WHERE id=?", Rows.str(p, "account_id"));
            accName = Rows.str(a, "name");
        }
        String ownerName = lookup.userName(Rows.str(p, "owner_user_id"));
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", Rows.str(p, "id"));
        v.put("ledgerId", ledgerId);
        v.put("planId", Rows.str(p, "plan_id"));
        v.put("planName", Rows.str(plan, "name"));
        v.put("direction", Rows.str(p, "direction"));
        v.put("occurrenceNo", Rows.lng(p, "occurrence_no"));
        v.put("periodNo", Rows.lng(p, "period_no"));
        v.put("businessDate", Rows.str(p, "business_date"));
        v.put("amount", Rows.lng(p, "amount"));
        v.put("categoryId", Rows.str(p, "category_id"));
        v.put("categoryName", catName);
        v.put("categoryPath", path);
        v.put("accountId", Rows.str(p, "account_id"));
        v.put("accountName", accName);
        v.put("ownerUserId", Rows.str(p, "owner_user_id"));
        v.put("ownerName", ownerName);
        v.put("tagIds", JsonUtil.stringList(Rows.str(p, "tag_ids_json")));
        v.put("remark", Rows.str(p, "remark"));
        v.put("liabilityId", Rows.str(p, "liability_id"));
        v.put("principalAmount", Rows.lng(p, "principal_amount"));
        v.put("interestAmount", Rows.lng(p, "interest_amount"));
        v.put("status", Rows.str(p, "status"));
        // 取值来源（展示用，按当前数据推导）
        Map<String, Object> src = new LinkedHashMap<>();
        Map<String, Object> preset = null;
        if (Rows.str(p, "period_no") != null) {
            preset = db.queryOne("SELECT id FROM plan_preset WHERE plan_id=? AND period_no=? AND deleted_seq=0",
                    Rows.str(p, "plan_id"), Rows.lng(p, "period_no"));
        } else {
            preset = db.queryOne("SELECT id FROM plan_preset WHERE plan_id=? AND occurrence_no=? AND deleted_seq=0",
                    Rows.str(p, "plan_id"), Rows.lng(p, "occurrence_no"));
        }
        src.put("usedPreset", preset != null);
        src.put("presetId", preset == null ? null : Rows.str(preset, "id"));
        src.put("inheritedFromRecordId", null);
        src.put("inheritedFromPendingId", null);
        v.put("source", src);
        v.put("createdAt", Rows.lng(p, "created_at"));
        v.put("updatedAt", Rows.lng(p, "updated_at"));
        return v;
    }

    private Map<String, Object> planView(Map<String, Object> p) {
        Map<String, Object> pend = activePending(Rows.str(p, "id"));
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", Rows.str(p, "id"));
        v.put("name", Rows.str(p, "name"));
        v.put("direction", Rows.str(p, "direction"));
        v.put("period", Rows.str(p, "period"));
        v.put("totalPeriods", Rows.lng(p, "total_periods"));
        v.put("periodNo", Rows.lng(p, "period_no"));
        v.put("occurrenceNo", Rows.lng(p, "occurrence_no"));
        v.put("status", Rows.str(p, "status"));
        v.put("pausedAt", Rows.lng(p, "paused_at"));
        v.put("remindEnabled", Rows.bool(p, "remind_enabled"));
        v.put("createdAt", Rows.lng(p, "created_at"));
        v.put("updatedAt", Rows.lng(p, "updated_at"));
        v.put("currentPending", pend == null ? null : pendingView(pend));
        return v;
    }

    public List<Map<String, Object>> listPlans(String userId, String ledgerId, String status) {
        access.requireMember(userId, ledgerId);
        List<Map<String, Object>> rows;
        if (status != null && !status.isBlank()) {
            if (!List.of("active", "paused", "ended").contains(status)) throw ApiException.of(1018, "status 非法");
            rows = db.query("SELECT * FROM plan WHERE ledger_id=? AND status=? AND deleted_seq=0 ORDER BY created_at ASC", ledgerId, status);
        } else {
            rows = db.query("SELECT * FROM plan WHERE ledger_id=? AND deleted_seq=0 ORDER BY created_at ASC", ledgerId);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) out.add(planView(r));
        return out;
    }

    public Map<String, Object> getPlan(String userId, String ledgerId, String planId) {
        access.requireMember(userId, ledgerId);
        return planView(planRow(ledgerId, planId));
    }

    /** 校验待办/预设字段；direction 决定类别、账户方向。返回规范后的值。 */
    private Map<String, Object> validatePendingValues(String ledgerId, String direction, Map<String, Object> vals,
                                                      boolean requireAmount) {
        Map<String, Object> out = new LinkedHashMap<>();
        Long amount = toLong(vals.get("amount"));
        if (amount == null) throw ApiException.of(1001, "金额不能为空");
        if (amount <= 0) throw ApiException.of(1002, "金额须为正整数");
        out.put("amount", amount);

        String categoryId = vals.get("categoryId") == null ? null : String.valueOf(vals.get("categoryId"));
        if (categoryId != null) {
            Map<String, Object> c = lookup.category(ledgerId, categoryId, true);
            if (!direction.equals(Rows.str(c, "direction"))) throw ApiException.of(1012, "类别方向与计划方向不符");
        }
        out.put("categoryId", categoryId);

        String accountId = vals.get("accountId") == null ? null : String.valueOf(vals.get("accountId"));
        if (accountId != null) lookup.activeAccount(ledgerId, accountId);
        out.put("accountId", accountId);

        String ownerId = vals.get("ownerUserId") == null ? null : String.valueOf(vals.get("ownerUserId"));
        if (ownerId != null) lookup.memberUser(ledgerId, ownerId);
        out.put("ownerUserId", ownerId);

        List<String> tagIds = vals.get("tagIds") == null ? new ArrayList<>() : new ArrayList<>(Core.stringList(vals.get("tagIds")));
        lookup.validateTags(ledgerId, tagIds);
        out.put("tagIds", tagIds);

        String remark = vals.get("remark") == null ? null : String.valueOf(vals.get("remark"));
        Core.checkLen(remark, Limits.REMARK, "备注");
        out.put("remark", remark);

        String liabilityId = vals.get("liabilityId") == null ? null : String.valueOf(vals.get("liabilityId"));
        Long pa = toLong(vals.get("principalAmount"));
        Long ia = toLong(vals.get("interestAmount"));
        if (liabilityId != null) {
            lookup.activeLiability(ledgerId, liabilityId);
            if (pa != null || ia != null) {
                LoanRules.Split split = LoanRules.split(amount, pa, ia);
                if (split == null) throw ApiException.of(1009, "本息之和须等于金额");
                pa = split.getPrincipal();
                ia = split.getInterest();
            }
        } else if (pa != null || ia != null) {
            throw ApiException.of(1009, "未关联负债不能填本息");
        }
        out.put("liabilityId", liabilityId);
        out.put("principalAmount", pa);
        out.put("interestAmount", ia);
        return out;
    }

    private static Long toLong(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.longValue();
        throw ApiException.of(1001, "数值格式错误");
    }

    @Transactional
    public Map<String, Object> createPlan(String userId, String ledgerId, Map<String, Object> raw) {
        access.requireLedger(userId, ledgerId, true, "plan.write");
        Body b = Body.of(raw);
        String name = b.optStr("name");
        if (name == null || name.isBlank()) throw ApiException.of(1001, "计划名称不能为空");
        name = name.trim();
        if (name.length() > Limits.PLAN_NAME) throw ApiException.of(1004, "计划名称不能超过 32 字符");
        String direction = b.optStr("direction");
        if (!"income".equals(direction) && !"expense".equals(direction)) throw ApiException.of(1005, "direction 非法");
        String period = b.optStr("period");
        if (PlanPeriod.fromCode(period) == null) throw ApiException.of(1005, "period 非法");
        Integer periodNo = b.optInt("periodNo", "periodNo");
        if (periodNo != null && periodNo <= 0) throw ApiException.of(1013, "periodNo 须大于 0");
        Integer totalPeriods = b.optInt("totalPeriods", "totalPeriods");
        if (totalPeriods != null && totalPeriods <= 0) throw ApiException.of(1013, "totalPeriods 须大于 0");
        if (periodNo != null && totalPeriods != null && periodNo > totalPeriods) throw ApiException.of(1013, "期号不能超过总期数");
        Integer occurrenceNo = b.optInt("occurrenceNo", "occurrenceNo");
        if (occurrenceNo == null) occurrenceNo = 1;
        if (occurrenceNo <= 0) throw ApiException.of(1013, "occurrenceNo 须大于 0");
        boolean remind = b.optBool("remindEnabled") == null || b.optBool("remindEnabled");
        Map<String, Object> first = b.optMap("first");
        if (first == null) throw ApiException.of(1013, "first 不能为空");
        Map<String, Object> vals = new LinkedHashMap<>(first);
        String date = vals.get("businessDate") == null ? null : String.valueOf(vals.get("businessDate"));
        if (date == null) throw ApiException.of(1003, "首笔业务日期不能为空");
        Core.parseDate(date, 1003, "首笔业务日期格式非法");
        Map<String, Object> norm = validatePendingValues(ledgerId, direction, vals, true);

        long now = Core.now();
        String planId = Core.ulid();
        db.update("INSERT INTO plan(id, ledger_id, name, direction, period, total_periods, period_no, occurrence_no, status, remind_enabled, created_by_user_id, created_at, updated_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,'active',?,?,?,?)",
                planId, ledgerId, name, direction, period, totalPeriods, periodNo, occurrenceNo, remind ? 1 : 0, userId, now, now);
        String pendingId = Core.ulid();
        db.update("INSERT INTO pending(id, ledger_id, plan_id, occurrence_no, period_no, direction, business_date, amount, category_id, account_id, owner_user_id, tag_ids_json, remark, liability_id, principal_amount, interest_amount, status, created_at, updated_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'pending',?,?)",
                pendingId, ledgerId, planId, occurrenceNo, periodNo, direction, date, norm.get("amount"),
                norm.get("categoryId"), norm.get("accountId"), norm.get("ownerUserId"),
                JsonUtil.stringify(norm.get("tagIds")), norm.get("remark"), norm.get("liabilityId"),
                norm.get("principalAmount"), norm.get("interestAmount"), now, now);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("plan", planView(db.queryOne("SELECT * FROM plan WHERE id=?", planId)));
        out.put("pending", pendingView(db.queryOne("SELECT * FROM pending WHERE id=?", pendingId)));
        return out;
    }

    @Transactional
    public Map<String, Object> patchPlan(String userId, String ledgerId, String planId, Map<String, Object> raw) {
        access.requireLedger(userId, ledgerId, true, "plan.write");
        Map<String, Object> plan = planRow(ledgerId, planId);
        if ("ended".equals(Rows.str(plan, "status"))) throw ApiException.of(5005, "计划已结束，不可修改");
        Body b = Body.of(raw);
        if (b.isEmpty()) throw ApiException.of(1001, "至少修改一项");
        String name = Rows.str(plan, "name");
        String period = Rows.str(plan, "period");
        Integer totalPeriods = plan.get("total_periods") == null ? null : Rows.integer(plan, "total_periods", 0);
        Integer periodNo = plan.get("period_no") == null ? null : Rows.integer(plan, "period_no", 0);
        Integer occurrenceNo = Rows.integer(plan, "occurrence_no", 1);
        boolean remind = Rows.bool(plan, "remind_enabled");
        if (b.has("name") && b.get("name") != null) {
            name = String.valueOf(b.get("name")).trim();
            if (name.isEmpty()) throw ApiException.of(1001, "计划名称不能为空");
            if (name.length() > Limits.PLAN_NAME) throw ApiException.of(1004, "计划名称不能超过 32 字符");
        }
        if (b.has("period") && b.get("period") != null) {
            period = String.valueOf(b.get("period"));
            if (PlanPeriod.fromCode(period) == null) throw ApiException.of(1005, "period 非法");
        }
        if (b.has("totalPeriods")) {
            Integer tp = b.optInt("totalPeriods", "totalPeriods");
            if (tp != null && tp <= 0) throw ApiException.of(1013, "totalPeriods 须大于 0");
            totalPeriods = tp;
        }
        if (b.has("periodNo")) {
            Integer pn = b.optInt("periodNo", "periodNo");
            boolean curHas = plan.get("period_no") != null;
            if (curHas != (pn != null)) throw ApiException.of(1013, "期号类型不可切换");
            if (pn != null && pn <= 0) throw ApiException.of(1013, "periodNo 须大于 0");
            if (pn != null) periodNo = pn;
        }
        if (b.has("occurrenceNo")) {
            Integer oc = b.optInt("occurrenceNo", "occurrenceNo");
            if (oc == null || oc <= 0) throw ApiException.of(1013, "occurrenceNo 须大于 0");
            occurrenceNo = oc;
        }
        if (b.has("remindEnabled")) {
            Boolean re = b.optBool("remindEnabled");
            if (re != null) remind = re;
        }
        if (totalPeriods != null && periodNo != null && periodNo > totalPeriods) throw ApiException.of(1013, "期号不能超过总期数");
        Map<String, Object> pend = activePending(planId);
        if (pend != null && occurrenceNo != Rows.integer(pend, "occurrence_no", 0)) {
            if (db.count("SELECT COUNT(*) FROM pending WHERE plan_id=? AND occurrence_no=? AND id<>?", planId, occurrenceNo, Rows.str(pend, "id")) > 0) {
                throw ApiException.of(5002, "目标序号已被占用");
            }
        }
        long now = Core.now();
        db.update("UPDATE plan SET name=?, period=?, total_periods=?, period_no=?, occurrence_no=?, remind_enabled=?, updated_at=? WHERE id=?",
                name, period, totalPeriods, periodNo, occurrenceNo, remind ? 1 : 0, now, planId);
        if (pend != null) {
            db.update("UPDATE pending SET period_no=?, occurrence_no=?, updated_at=? WHERE id=?",
                    periodNo, occurrenceNo, now, Rows.str(pend, "id"));
        }
        return planView(db.queryOne("SELECT * FROM plan WHERE id=?", planId));
    }

    @Transactional
    public Map<String, Object> pausePlan(String userId, String ledgerId, String planId) {
        access.requireLedger(userId, ledgerId, true, "plan.write");
        Map<String, Object> plan = planRow(ledgerId, planId);
        if (!"active".equals(Rows.str(plan, "status"))) throw ApiException.of(5005, "计划当前状态不允许该操作");
        long now = Core.now();
        db.update("UPDATE plan SET status='paused', paused_at=?, updated_at=? WHERE id=? AND status='active'", now, now, planId);
        db.update("UPDATE pending SET status='frozen', updated_at=? WHERE plan_id=? AND status='pending' AND deleted_seq=0", now, planId);
        return planView(db.queryOne("SELECT * FROM plan WHERE id=?", planId));
    }

    @Transactional
    public Map<String, Object> resumePlan(String userId, String ledgerId, String planId) {
        access.requireLedger(userId, ledgerId, true, "plan.write");
        Map<String, Object> plan = planRow(ledgerId, planId);
        if (!"paused".equals(Rows.str(plan, "status"))) throw ApiException.of(5005, "计划当前状态不允许该操作");
        long now = Core.now();
        Map<String, Object> pend = activePending(planId);
        if (pend == null) {
            db.update("UPDATE plan SET status='active', paused_at=NULL, updated_at=? WHERE id=?", now, planId);
            return planView(db.queryOne("SELECT * FROM plan WHERE id=?", planId));
        }
        String d0 = Rows.str(pend, "business_date");
        PlanPeriod period = PlanPeriod.fromCode(Rows.str(plan, "period"));
        if (period == null) throw ApiException.of(1005, "周期枚举非法");
        BusinessDate anchor = BusinessDate.parse(d0);
        if (anchor == null) throw ApiException.of(1003, "业务日期格式非法");
        LocalDate today = Core.today();
        BusinessDate todayDate = BusinessDate.of(today.getYear(), today.getMonthValue(), today.getDayOfMonth());
        int k = PlanCycle.resumeShift(period, anchor, todayDate);
        String newDate = PlanCycle.advance(period, anchor, k).toString();
        long newOcc = Rows.lng(pend, "occurrence_no", 1) + k;
        Integer pendPeriod = pend.get("period_no") == null ? null : Rows.integer(pend, "period_no", 0);
        Integer newPeriod = pendPeriod == null ? null : pendPeriod + k;
        Integer totalPeriods = plan.get("total_periods") == null ? null : Rows.integer(plan, "total_periods", 0);
        if (PlanCycle.exceedsTotal(newPeriod, totalPeriods)) {
            db.update("UPDATE plan SET status='ended', paused_at=NULL, updated_at=? WHERE id=?", now, planId);
            db.update("UPDATE pending SET status='skipped', updated_at=? WHERE id=?", now, Rows.str(pend, "id"));
            return planView(db.queryOne("SELECT * FROM plan WHERE id=?", planId));
        }
        db.update("UPDATE pending SET occurrence_no=?, period_no=?, business_date=?, status='pending', updated_at=? WHERE id=?",
                newOcc, newPeriod, newDate, now, Rows.str(pend, "id"));
        db.update("UPDATE plan SET status='active', paused_at=NULL, occurrence_no=?, period_no=?, updated_at=? WHERE id=?",
                newOcc, newPeriod, now, planId);
        return planView(db.queryOne("SELECT * FROM plan WHERE id=?", planId));
    }

    @Transactional
    public Map<String, Object> endPlan(String userId, String ledgerId, String planId) {
        access.requireLedger(userId, ledgerId, true, "plan.write");
        Map<String, Object> plan = planRow(ledgerId, planId);
        if ("ended".equals(Rows.str(plan, "status"))) return planView(plan);
        long now = Core.now();
        db.update("UPDATE plan SET status='ended', paused_at=NULL, updated_at=? WHERE id=?", now, planId);
        db.update("UPDATE pending SET status='skipped', updated_at=? WHERE plan_id=? AND status IN ('pending','frozen') AND deleted_seq=0", now, planId);
        return planView(db.queryOne("SELECT * FROM plan WHERE id=?", planId));
    }

    // ================= 按期预设 =================

    private Map<String, Object> presetView(Map<String, Object> r) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", Rows.str(r, "id"));
        v.put("planId", Rows.str(r, "plan_id"));
        v.put("periodNo", Rows.lng(r, "period_no"));
        v.put("occurrenceNo", Rows.lng(r, "occurrence_no"));
        v.put("amount", Rows.lng(r, "amount"));
        v.put("categoryId", Rows.str(r, "category_id"));
        v.put("accountId", Rows.str(r, "account_id"));
        v.put("ownerUserId", Rows.str(r, "owner_user_id"));
        String tj = Rows.str(r, "tag_ids_json");
        v.put("tagIds", tj == null ? null : JsonUtil.stringList(tj));
        v.put("remark", Rows.str(r, "remark"));
        v.put("liabilityId", Rows.str(r, "liability_id"));
        v.put("principalAmount", Rows.lng(r, "principal_amount"));
        v.put("interestAmount", Rows.lng(r, "interest_amount"));
        v.put("clearedFields", JsonUtil.stringList(Rows.str(r, "cleared_fields")));
        v.put("updatedAt", Rows.lng(r, "updated_at"));
        return v;
    }

    public List<Map<String, Object>> listPresets(String userId, String ledgerId, String planId) {
        access.requireMember(userId, ledgerId);
        planRow(ledgerId, planId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : db.query(
                "SELECT * FROM plan_preset WHERE ledger_id=? AND plan_id=? AND deleted_seq=0 ORDER BY COALESCE(period_no, occurrence_no) ASC",
                ledgerId, planId)) {
            out.add(presetView(r));
        }
        return out;
    }

    private Map<String, Object> validatePreset(String ledgerId, Map<String, Object> plan, Map<String, Object> raw,
                                               boolean create, Map<String, Object> existing) {
        Body b = Body.of(raw);
        String direction = Rows.str(plan, "direction");
        Integer periodNo = b.optInt("periodNo", "periodNo");
        Integer occurrenceNo = b.optInt("occurrenceNo", "occurrenceNo");
        if (!create && existing != null) {
            Long curP = Rows.lng(existing, "period_no");
            Long curO = Rows.lng(existing, "occurrence_no");
            if (b.has("periodNo") && !java.util.Objects.equals(periodNo == null ? null : periodNo.longValue(), curP)) {
                throw ApiException.of(1019, "目标键不可修改");
            }
            if (b.has("occurrenceNo") && !java.util.Objects.equals(occurrenceNo == null ? null : occurrenceNo.longValue(), curO)) {
                throw ApiException.of(1019, "目标键不可修改");
            }
            periodNo = curP == null ? null : curP.intValue();
            occurrenceNo = curO == null ? null : curO.intValue();
        } else {
            if ((periodNo == null) == (occurrenceNo == null)) throw ApiException.of(1013, "periodNo 与 occurrenceNo 须恰有其一");
            boolean planHasPeriod = plan.get("period_no") != null;
            if (planHasPeriod && periodNo == null) throw ApiException.of(1013, "该计划须用 periodNo 指定目标期");
            if (!planHasPeriod && occurrenceNo == null) throw ApiException.of(1013, "该计划须用 occurrenceNo 指定目标序号");
            if (periodNo != null && periodNo <= 0) throw ApiException.of(1013, "periodNo 须大于 0");
            if (occurrenceNo != null && occurrenceNo <= 0) throw ApiException.of(1013, "occurrenceNo 须大于 0");
            if (periodNo != null && plan.get("total_periods") != null && periodNo > Rows.integer(plan, "total_periods", 0)) {
                throw ApiException.of(1013, "期号不能超过总期数");
            }
            if (create) {
                if (periodNo != null && db.count("SELECT COUNT(*) FROM plan_preset WHERE plan_id=? AND period_no=? AND deleted_seq=0",
                        Rows.str(plan, "id"), periodNo) > 0) throw ApiException.of(5002, "该目标已有有效预设");
                if (occurrenceNo != null && db.count("SELECT COUNT(*) FROM plan_preset WHERE plan_id=? AND occurrence_no=? AND deleted_seq=0",
                        Rows.str(plan, "id"), occurrenceNo) > 0) throw ApiException.of(5002, "该目标已有有效预设");
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("periodNo", periodNo);
        out.put("occurrenceNo", occurrenceNo);
        Long amount = b.optLong("amount", "amount");
        if (amount != null && amount == 0) throw ApiException.of(1002, "金额不能为 0");
        out.put("amount", amount);
        String categoryId = b.optStr("categoryId");
        if (categoryId != null) {
            Map<String, Object> c = lookup.category(ledgerId, categoryId, true);
            if (!direction.equals(Rows.str(c, "direction"))) throw ApiException.of(1012, "类别方向与计划方向不符");
        }
        out.put("categoryId", categoryId);
        String accountId = b.optStr("accountId");
        if (accountId != null) lookup.activeAccount(ledgerId, accountId);
        out.put("accountId", accountId);
        String ownerUserId = b.optStr("ownerUserId");
        if (ownerUserId != null) lookup.memberUser(ledgerId, ownerUserId);
        out.put("ownerUserId", ownerUserId);
        List<String> tagIds = b.optStringList("tagIds");
        if (tagIds != null) lookup.validateTags(ledgerId, tagIds);
        out.put("tagIds", tagIds);
        String remark = b.optStr("remark");
        Core.checkLen(remark, Limits.REMARK, "备注");
        out.put("remark", remark);
        String liabilityId = b.optStr("liabilityId");
        if (liabilityId != null) lookup.activeLiability(ledgerId, liabilityId);
        out.put("liabilityId", liabilityId);
        Long pa = b.optLong("principalAmount", "principalAmount");
        Long ia = b.optLong("interestAmount", "interestAmount");
        if (amount != null && !LoanRules.sumMatches(amount, pa, ia)) throw ApiException.of(1009, "本息之和须等于金额");
        out.put("principalAmount", pa);
        out.put("interestAmount", ia);
        List<String> cleared = b.optStringList("clearedFields");
        if (cleared == null) cleared = new ArrayList<>();
        for (String f : cleared) {
            if (!CLEARABLE.contains(f)) throw ApiException.of(1013, "不允许清空字段：" + f);
        }
        out.put("clearedFields", cleared);
        return out;
    }

    @Transactional
    public Map<String, Object> createPreset(String userId, String ledgerId, String planId, Map<String, Object> raw) {
        access.requireLedger(userId, ledgerId, true, "plan.write");
        Map<String, Object> plan = planRow(ledgerId, planId);
        Map<String, Object> v = validatePreset(ledgerId, plan, raw, true, null);
        String id = Core.ulid();
        long now = Core.now();
        db.update("INSERT INTO plan_preset(id, ledger_id, plan_id, period_no, occurrence_no, amount, category_id, account_id, owner_user_id, tag_ids_json, remark, liability_id, principal_amount, interest_amount, cleared_fields, created_at, updated_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                id, ledgerId, planId, v.get("periodNo"), v.get("occurrenceNo"), v.get("amount"), v.get("categoryId"),
                v.get("accountId"), v.get("ownerUserId"), v.get("tagIds") == null ? null : JsonUtil.stringify(v.get("tagIds")),
                v.get("remark"), v.get("liabilityId"), v.get("principalAmount"), v.get("interestAmount"),
                JsonUtil.stringify(v.get("clearedFields")), now, now);
        return presetView(db.queryOne("SELECT * FROM plan_preset WHERE id=?", id));
    }

    @Transactional
    public Map<String, Object> updatePreset(String userId, String ledgerId, String planId, String presetId, Map<String, Object> raw) {
        access.requireLedger(userId, ledgerId, true, "plan.write");
        Map<String, Object> plan = planRow(ledgerId, planId);
        Map<String, Object> existing = db.queryOne(
                "SELECT * FROM plan_preset WHERE id=? AND ledger_id=? AND plan_id=? AND deleted_seq=0", presetId, ledgerId, planId);
        if (existing == null) throw ApiException.of(4007, "预设不存在");
        Map<String, Object> v = validatePreset(ledgerId, plan, raw, false, existing);
        db.update("UPDATE plan_preset SET amount=?, category_id=?, account_id=?, owner_user_id=?, tag_ids_json=?, remark=?, liability_id=?, principal_amount=?, interest_amount=?, cleared_fields=?, updated_at=? WHERE id=?",
                v.get("amount"), v.get("categoryId"), v.get("accountId"), v.get("ownerUserId"),
                v.get("tagIds") == null ? null : JsonUtil.stringify(v.get("tagIds")), v.get("remark"),
                v.get("liabilityId"), v.get("principalAmount"), v.get("interestAmount"),
                JsonUtil.stringify(v.get("clearedFields")), Core.now(), presetId);
        return presetView(db.queryOne("SELECT * FROM plan_preset WHERE id=?", presetId));
    }

    @Transactional
    public void deletePreset(String userId, String ledgerId, String planId, String presetId) {
        access.requireLedger(userId, ledgerId, true, "plan.write");
        planRow(ledgerId, planId);
        Map<String, Object> existing = db.queryOne(
                "SELECT * FROM plan_preset WHERE id=? AND ledger_id=? AND plan_id=? AND deleted_seq=0", presetId, ledgerId, planId);
        if (existing == null) throw ApiException.of(4007, "预设不存在");
        long now = Core.now();
        db.update("UPDATE plan_preset SET deleted_seq=?, updated_at=? WHERE id=?", now, now, presetId);
    }

    // ================= 待办 =================

    public List<Map<String, Object>> listPendings(String userId, String ledgerId, String planId, String status) {
        access.requireMember(userId, ledgerId);
        String st = status == null || status.isBlank() ? "active" : status;
        String whereStatus;
        switch (st) {
            case "active" -> whereStatus = " AND status IN ('pending','frozen')";
            case "pending" -> whereStatus = " AND status='pending'";
            case "frozen" -> whereStatus = " AND status='frozen'";
            case "all" -> whereStatus = "";
            default -> throw ApiException.of(1018, "status 非法");
        }
        StringBuilder sql = new StringBuilder("SELECT * FROM pending WHERE ledger_id=? AND deleted_seq=0" + whereStatus);
        List<Object> args = new ArrayList<>();
        args.add(ledgerId);
        if (planId != null && !planId.isBlank()) {
            sql.append(" AND plan_id=?");
            args.add(planId);
        }
        sql.append(" ORDER BY business_date ASC, occurrence_no ASC");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : db.query(sql.toString(), args.toArray())) out.add(pendingView(r));
        return out;
    }

    private Map<String, Object> pendingValuesFromRow(Map<String, Object> p) {
        Map<String, Object> vals = new LinkedHashMap<>();
        vals.put("amount", Rows.lng(p, "amount"));
        vals.put("categoryId", Rows.str(p, "category_id"));
        vals.put("accountId", Rows.str(p, "account_id"));
        vals.put("ownerUserId", Rows.str(p, "owner_user_id"));
        vals.put("tagIds", JsonUtil.stringList(Rows.str(p, "tag_ids_json")));
        vals.put("remark", Rows.str(p, "remark"));
        vals.put("liabilityId", Rows.str(p, "liability_id"));
        vals.put("principalAmount", Rows.lng(p, "principal_amount"));
        vals.put("interestAmount", Rows.lng(p, "interest_amount"));
        return vals;
    }

    private Map<String, Object> applyPendingPatch(String ledgerId, Map<String, Object> plan, Map<String, Object> pend,
                                                  Map<String, Object> raw) {
        Map<String, Object> vals = pendingValuesFromRow(pend);
        Body b = Body.of(raw);
        if (b.has("amount")) vals.put("amount", b.get("amount"));
        if (b.has("categoryId")) vals.put("categoryId", b.optStr("categoryId"));
        if (b.has("accountId")) vals.put("accountId", b.optStr("accountId"));
        if (b.has("ownerUserId")) vals.put("ownerUserId", b.optStr("ownerUserId"));
        if (b.has("tagIds")) vals.put("tagIds", b.optStringList("tagIds") == null ? new ArrayList<>() : b.optStringList("tagIds"));
        if (b.has("remark")) vals.put("remark", b.optStr("remark"));
        if (b.has("liabilityId")) vals.put("liabilityId", b.optStr("liabilityId"));
        if (b.has("principalAmount")) vals.put("principalAmount", b.get("principalAmount"));
        if (b.has("interestAmount")) vals.put("interestAmount", b.get("interestAmount"));
        Map<String, Object> norm = validatePendingValues(ledgerId, Rows.str(plan, "direction"), vals, true);
        String date = Rows.str(pend, "business_date");
        if (b.has("businessDate") && b.get("businessDate") != null) {
            date = String.valueOf(b.get("businessDate"));
            Core.parseDate(date, 1003, "业务日期格式非法");
        }
        long now = Core.now();
        db.update("UPDATE pending SET business_date=?, amount=?, category_id=?, account_id=?, owner_user_id=?, tag_ids_json=?, remark=?, liability_id=?, principal_amount=?, interest_amount=?, updated_at=? WHERE id=?",
                date, norm.get("amount"), norm.get("categoryId"), norm.get("accountId"), norm.get("ownerUserId"),
                JsonUtil.stringify(norm.get("tagIds")), norm.get("remark"), norm.get("liabilityId"),
                norm.get("principalAmount"), norm.get("interestAmount"), now, Rows.str(pend, "id"));
        return validatePendingValues(ledgerId, Rows.str(plan, "direction"), norm, true);
    }

    @Transactional
    public Map<String, Object> patchPending(String userId, String ledgerId, String pendingId, Map<String, Object> raw) {
        access.requireLedger(userId, ledgerId, true, "plan.write");
        Map<String, Object> pend = db.queryOne("SELECT * FROM pending WHERE id=? AND ledger_id=? AND deleted_seq=0", pendingId, ledgerId);
        if (pend == null) throw ApiException.of(4007, "待办不存在");
        if (!"pending".equals(Rows.str(pend, "status"))) throw ApiException.of(5004, "待办状态不允许该操作");
        Map<String, Object> plan = db.queryOne("SELECT * FROM plan WHERE id=?", Rows.str(pend, "plan_id"));
        if (plan == null) throw ApiException.of(4007, "计划不存在");
        Body b = Body.of(raw);
        if (b.isEmpty()) throw ApiException.of(1001, "至少修改一项");
        applyPendingPatch(ledgerId, plan, pend, raw);
        return pendingView(db.queryOne("SELECT * FROM pending WHERE id=?", pendingId));
    }

    private Map<String, Object> recordSource(Map<String, Object> rec) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("amount", Rows.lng(rec, "amount"));
        s.put("categoryId", Rows.str(rec, "category_id"));
        s.put("accountId", "expense".equals(Rows.str(rec, "business_type"))
                ? Rows.str(rec, "from_account_id") : Rows.str(rec, "to_account_id"));
        s.put("ownerUserId", Rows.str(rec, "owner_user_id"));
        List<String> tags = new ArrayList<>();
        for (Map<String, Object> t : JsonUtil.mapList(Rows.str(rec, "tag_snapshots_json"))) tags.add(String.valueOf(t.get("id")));
        s.put("tagIds", tags);
        s.put("remark", Rows.str(rec, "remark_snapshot"));
        s.put("liabilityId", Rows.str(rec, "liability_id"));
        s.put("principalAmount", Rows.lng(rec, "principal_amount"));
        s.put("interestAmount", Rows.lng(rec, "interest_amount"));
        s.put("businessDate", Rows.str(rec, "business_date"));
        return s;
    }

    private Map<String, Object> pendingSource(Map<String, Object> p) {
        Map<String, Object> s = pendingValuesFromRow(p);
        s.put("businessDate", Rows.str(p, "business_date"));
        return s;
    }

    private Map<String, Object> generateNext(Map<String, Object> plan, Map<String, Object> source, int currentOcc, Integer currentPeriod) {
        String planId = Rows.str(plan, "id");
        String ledgerId = Rows.str(plan, "ledger_id");
        int nextOcc = PlanCycle.nextOccurrence(currentOcc);
        Integer nextPeriod = PlanCycle.nextPeriodNo(currentPeriod);
        PlanPeriod period = PlanPeriod.fromCode(Rows.str(plan, "period"));
        if (period == null) throw ApiException.of(1005, "周期枚举非法");
        String nextDate = PlanCycle.advanceText(period, String.valueOf(source.get("businessDate")), 1);
        Integer totalPeriods = plan.get("total_periods") == null ? null : Rows.integer(plan, "total_periods", 0);
        long now = Core.now();
        if (PlanCycle.exceedsTotal(nextPeriod, totalPeriods)) {
            db.update("UPDATE plan SET status='ended', updated_at=? WHERE id=?", now, planId);
            return null;
        }
        Map<String, Object> preset;
        if (nextPeriod != null) {
            preset = db.queryOne("SELECT * FROM plan_preset WHERE plan_id=? AND period_no=? AND deleted_seq=0", planId, nextPeriod);
        } else {
            preset = db.queryOne("SELECT * FROM plan_preset WHERE plan_id=? AND occurrence_no=? AND deleted_seq=0", planId, nextOcc);
        }
        Set<String> cleared = new HashSet<>();
        if (preset != null) cleared.addAll(JsonUtil.stringList(Rows.str(preset, "cleared_fields")));

        Object amount = source.get("amount");
        if (preset != null && preset.get("amount") != null) amount = Rows.lng(preset, "amount");
        Object categoryId = pick(preset, cleared, "category_id", "categoryId", source.get("categoryId"));
        Object accountId = pick(preset, cleared, "account_id", "accountId", source.get("accountId"));
        Object ownerUserId = pick(preset, cleared, "owner_user_id", "ownerUserId", source.get("ownerUserId"));
        Object remark = pick(preset, cleared, "remark", "remark", source.get("remark"));
        Object liabilityId = pick(preset, cleared, "liability_id", "liabilityId", source.get("liabilityId"));
        Object pa = pick(preset, cleared, "principal_amount", "principalAmount", source.get("principalAmount"));
        Object ia = pick(preset, cleared, "interest_amount", "interestAmount", source.get("interestAmount"));
        List<String> tagIds;
        if (preset != null && Rows.str(preset, "tag_ids_json") != null
                && !cleared.contains("tags")) {
            tagIds = JsonUtil.stringList(Rows.str(preset, "tag_ids_json"));
        } else if (cleared.contains("tags")) {
            tagIds = new ArrayList<>();
        } else {
            tagIds = new ArrayList<>(Core.stringList(source.get("tagIds")));
        }
        String id = Core.ulid();
        db.update("INSERT INTO pending(id, ledger_id, plan_id, occurrence_no, period_no, direction, business_date, amount, category_id, account_id, owner_user_id, tag_ids_json, remark, liability_id, principal_amount, interest_amount, status, created_at, updated_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'pending',?,?)",
                id, ledgerId, planId, nextOcc, nextPeriod, Rows.str(plan, "direction"), nextDate, amount, categoryId,
                accountId, ownerUserId, JsonUtil.stringify(tagIds), remark, liabilityId, pa, ia, now, now);
        db.update("UPDATE plan SET occurrence_no=?, period_no=?, updated_at=? WHERE id=?", nextOcc, nextPeriod, now, planId);
        return db.queryOne("SELECT * FROM pending WHERE id=?", id);
    }

    private static Object pick(Map<String, Object> preset, Set<String> cleared, String clearedName, String col, Object inherit) {
        if (cleared.contains(clearedName)) return null;
        if (preset != null && preset.get(col) != null) return preset.get(col);
        return inherit;
    }

    @Transactional
    public Map<String, Object> confirmPending(String userId, String ledgerId, String pendingId, Map<String, Object> raw) {
        access.requireLedger(userId, ledgerId, true, "plan.write");
        Map<String, Object> pend = db.queryOne("SELECT * FROM pending WHERE id=? AND ledger_id=? AND deleted_seq=0", pendingId, ledgerId);
        if (pend == null) throw ApiException.of(4007, "待办不存在");
        if (!"pending".equals(Rows.str(pend, "status"))) throw ApiException.of(5004, "待办状态不允许该操作");
        Map<String, Object> plan = db.queryOne("SELECT * FROM plan WHERE id=?", Rows.str(pend, "plan_id"));
        if (plan == null) throw ApiException.of(4007, "计划不存在");
        if (!"active".equals(Rows.str(plan, "status"))) throw ApiException.of(5005, "计划当前状态不允许该操作");
        Body b = Body.of(raw);
        if (!b.isEmpty()) applyPendingPatch(ledgerId, plan, pend, raw);
        pend = db.queryOne("SELECT * FROM pending WHERE id=?", pendingId);
        String direction = Rows.str(plan, "direction");
        if (Rows.str(pend, "category_id") == null) throw ApiException.of(1020, "确认前必须选择类别");

        Map<String, Object> cat = lookup.category(ledgerId, Rows.str(pend, "category_id"), true);
        if (!direction.equals(Rows.str(cat, "direction"))) throw ApiException.of(1012, "类别方向与计划方向不符");
        String accountId = Rows.str(pend, "account_id");
        Map<String, Object> acc = accountId == null ? null : lookup.activeAccount(ledgerId, accountId);
        String ownerId = Rows.str(pend, "owner_user_id");
        String ownerName = ownerId == null ? null : access.displayName(lookup.memberUser(ledgerId, ownerId));
        List<String> tagIds = JsonUtil.stringList(Rows.str(pend, "tag_ids_json"));
        lookup.validateTags(ledgerId, tagIds);
        String liabilityId = Rows.str(pend, "liability_id");
        String liabilityName = null;
        if (liabilityId != null) liabilityName = Rows.str(lookup.activeLiability(ledgerId, liabilityId), "name");
        Core.parseDate(Rows.str(pend, "business_date"), 1003, "业务日期格式非法");

        long now = Core.now();
        RecordDraft d = new RecordDraft();
        d.id = Core.ulid();
        d.ledgerId = ledgerId;
        d.businessType = direction;
        d.recordRole = "normal";
        d.logicalRecordId = Core.ulid();
        d.operationId = Core.ulid();
        d.actorUserId = userId;
        d.actorNameSnapshot = access.displayName(access.user(userId));
        d.ownerUserId = ownerId;
        d.ownerNameSnapshot = ownerName;
        d.categoryId = Rows.str(pend, "category_id");
        d.categoryNameSnapshot = Rows.str(cat, "name");
        d.categoryPathSnapshot = lookup.categoryPath(ledgerId, d.categoryId);
        d.tagSnapshotsJson = support.tagsJson(tagIds);
        if (acc != null) {
            if ("expense".equals(direction)) {
                d.fromAccountId = accountId;
                d.fromAccountNameSnapshot = Rows.str(acc, "name");
                d.fromAccountTailSnapshot = Rows.str(acc, "tail_no");
            } else {
                d.toAccountId = accountId;
                d.toAccountNameSnapshot = Rows.str(acc, "name");
                d.toAccountTailSnapshot = Rows.str(acc, "tail_no");
            }
        }
        d.liabilityId = liabilityId;
        d.liabilityNameSnapshot = liabilityName;
        d.amount = Rows.lng(pend, "amount", 0);
        d.principalAmount = Rows.lng(pend, "principal_amount");
        d.interestAmount = Rows.lng(pend, "interest_amount");
        d.businessDate = Rows.str(pend, "business_date");
        d.createdAt = now;
        d.remarkSnapshot = Rows.str(pend, "remark");
        d.planId = Rows.str(plan, "id");
        d.planDirection = direction;
        d.occurrenceNo = Rows.lng(pend, "occurrence_no");
        d.periodNo = Rows.lng(pend, "period_no");
        Map<String, Object> recRow = support.append(ledgerId, d);

        db.update("UPDATE pending SET status='confirmed', record_id=?, logical_record_id=?, updated_at=? WHERE id=? AND status='pending'",
                d.id, d.logicalRecordId, now, pendingId);
        Map<String, Object> source = recordSource(recRow);
        Map<String, Object> next = generateNext(plan, source,
                Rows.integer(pend, "occurrence_no", 1), pend.get("period_no") == null ? null : Rows.integer(pend, "period_no", 0));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("record", support.recordView(recRow));
        out.put("nextPending", next == null ? null : pendingView(next));
        out.put("plan", planView(db.queryOne("SELECT * FROM plan WHERE id=?", Rows.str(plan, "id"))));
        return out;
    }

    @Transactional
    public Map<String, Object> skipPending(String userId, String ledgerId, String pendingId) {
        access.requireLedger(userId, ledgerId, true, "plan.write");
        Map<String, Object> pend = db.queryOne("SELECT * FROM pending WHERE id=? AND ledger_id=? AND deleted_seq=0", pendingId, ledgerId);
        if (pend == null) throw ApiException.of(4007, "待办不存在");
        if (!"pending".equals(Rows.str(pend, "status"))) throw ApiException.of(5004, "待办状态不允许该操作");
        Map<String, Object> plan = db.queryOne("SELECT * FROM plan WHERE id=?", Rows.str(pend, "plan_id"));
        if (plan == null) throw ApiException.of(4007, "计划不存在");
        long now = Core.now();
        db.update("UPDATE pending SET status='skipped', updated_at=? WHERE id=?", now, pendingId);
        // 继承来源：本系列最近一笔已确认有效流水；若无则用被跳过待办本身
        Map<String, Object> latest = null;
        for (Map<String, Object> r : support.effectiveRows(ledgerId)) {
            if (Rows.str(plan, "id").equals(Rows.str(r, "plan_id"))) latest = r;
        }
        Map<String, Object> source = latest != null ? recordSource(latest) : pendingSource(pend);
        Map<String, Object> next = generateNext(plan, source,
                Rows.integer(pend, "occurrence_no", 1), pend.get("period_no") == null ? null : Rows.integer(pend, "period_no", 0));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("skipped", pendingView(db.queryOne("SELECT * FROM pending WHERE id=?", pendingId)));
        out.put("nextPending", next == null ? null : pendingView(next));
        out.put("plan", planView(db.queryOne("SELECT * FROM plan WHERE id=?", Rows.str(plan, "id"))));
        return out;
    }

    // ================= 预算 =================

    private static void validatePeriod(String periodType, String periodKey) {
        if (!BudgetPeriod.isValidType(periodType)) throw ApiException.of(1014, "periodType 非法");
        if (periodKey == null) throw ApiException.of(1014, "periodKey 不能为空");
        if (!BudgetPeriod.isValidKey(periodType, periodKey)) {
            throw ApiException.of(1014, "month".equals(periodType) ? "periodKey 须为 YYYY-MM" : "periodKey 须为 YYYY");
        }
    }

    private Map<String, Object> budgetView(Map<String, Object> r) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", Rows.str(r, "id"));
        v.put("periodType", Rows.str(r, "period_type"));
        v.put("periodKey", Rows.str(r, "period_key"));
        v.put("direction", Rows.str(r, "direction"));
        v.put("categoryId", Rows.str(r, "category_id"));
        v.put("amount", Rows.lng(r, "amount"));
        return v;
    }

    public List<Map<String, Object>> listBudgets(String userId, String ledgerId, String periodType, String periodKey) {
        access.requireMember(userId, ledgerId);
        validatePeriod(periodType, periodKey);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : db.query(
                "SELECT * FROM budget WHERE ledger_id=? AND period_type=? AND period_key=? AND deleted_seq=0 ORDER BY direction ASC, IFNULL(category_id,'') ASC",
                ledgerId, periodType, periodKey)) {
            out.add(budgetView(r));
        }
        return out;
    }

    @Transactional
    public List<Map<String, Object>> putBudgets(String userId, String ledgerId, Map<String, Object> raw) {
        access.requireLedger(userId, ledgerId, true, "budget.write");
        Body b = Body.of(raw);
        String periodType = b.optStr("periodType");
        String periodKey = b.optStr("periodKey");
        validatePeriod(periodType, periodKey);
        List<Object> items = b.optList("items", "items");
        if (items == null) throw ApiException.of(1014, "items 不能为空");
        Set<String> seen = new HashSet<>();
        long now = Core.now();
        List<Map<String, Object>> parsed = new ArrayList<>();
        for (Object o : items) {
            if (!(o instanceof Map<?, ?> m)) throw ApiException.of(1001, "items 元素格式错误");
            Map<String, Object> mm = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) mm.put(String.valueOf(e.getKey()), e.getValue());
            Body ib = Body.of(mm);
            String direction = ib.optStr("direction");
            if (!"income".equals(direction) && !"expense".equals(direction)) throw ApiException.of(1014, "direction 非法");
            String categoryId = ib.optStr("categoryId");
            if (categoryId != null) {
                Map<String, Object> c = lookup.category(ledgerId, categoryId, true);
                if (!direction.equals(Rows.str(c, "direction"))) throw ApiException.of(1012, "类别方向与预算方向不符");
            }
            Long amount = ib.optLong("amount", "amount");
            if (amount == null || amount < 0) throw ApiException.of(1014, "预算金额不能为负");
            if (!seen.add(direction + "|" + (categoryId == null ? "" : categoryId))) throw ApiException.of(1001, "预算项重复");
            Map<String, Object> p = new HashMap<>();
            p.put("direction", direction);
            p.put("categoryId", categoryId);
            p.put("amount", amount);
            parsed.add(p);
        }
        for (Map<String, Object> p : parsed) {
            String direction = String.valueOf(p.get("direction"));
            String categoryId = (String) p.get("categoryId");
            long amount = (Long) p.get("amount");
            Map<String, Object> row = db.queryOne(
                    "SELECT * FROM budget WHERE ledger_id=? AND period_type=? AND period_key=? AND direction=? AND IFNULL(category_id,'')=? AND deleted_seq=0",
                    ledgerId, periodType, periodKey, direction, categoryId == null ? "" : categoryId);
            if (amount == 0) {
                if (row != null) db.update("UPDATE budget SET deleted_seq=?, updated_at=? WHERE id=?", now, now, Rows.str(row, "id"));
            } else if (row == null) {
                db.update("INSERT INTO budget(id, ledger_id, period_type, period_key, direction, category_id, amount, created_by_user_id, created_at, updated_at) "
                                + "VALUES (?,?,?,?,?,?,?,?,?,?)",
                        Core.ulid(), ledgerId, periodType, periodKey, direction, categoryId, amount, userId, now, now);
            } else {
                db.update("UPDATE budget SET amount=?, updated_at=? WHERE id=?", amount, now, Rows.str(row, "id"));
            }
        }
        return listBudgets(userId, ledgerId, periodType, periodKey);
    }
}
