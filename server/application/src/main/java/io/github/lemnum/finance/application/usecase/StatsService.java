package io.github.lemnum.finance.application.usecase;

import io.github.lemnum.finance.application.domain.ApiException;
import io.github.lemnum.finance.application.domain.Body;
import io.github.lemnum.finance.application.domain.Core;
import io.github.lemnum.finance.application.domain.JsonUtil;
import io.github.lemnum.finance.application.domain.RecordDraft;
import io.github.lemnum.finance.application.domain.Rows;
import io.github.lemnum.finance.application.port.SqlGateway;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/** 首页 / 统计 / 预算对比 / 配置事件 / 链校验（全部从链上有效记录投影）。 */
@Service
public class StatsService {
    private final SqlGateway db;
    private final AccessService access;
    private final RecordSupport support;
    private final LookupSupport lookup;
    private final PlanService planService;

    public StatsService(SqlGateway db, AccessService access, RecordSupport support, LookupSupport lookup, PlanService planService) {
        this.db = db;
        this.access = access;
        this.support = support;
        this.lookup = lookup;
        this.planService = planService;
    }

    // ---------------- 筛选 ----------------

    private static String param(Map<String, String> p, String key) {
        String v = p.get(key);
        return v == null || v.isBlank() ? null : v;
    }

    private record Filter(String dateFrom, String dateTo, String ownerUserId, String categoryId, boolean includeSubs,
                          String tagId, String accountId, String assetId) {}

    private Filter parseFilter(String ledgerId, Map<String, String> params) {
        String dateFrom = param(params, "dateFrom");
        String dateTo = param(params, "dateTo");
        if (dateFrom != null) Core.parseDate(dateFrom, 1003, "dateFrom 格式非法");
        if (dateTo != null) Core.parseDate(dateTo, 1003, "dateTo 格式非法");
        if (dateFrom != null && dateTo != null && dateFrom.compareTo(dateTo) > 0) throw ApiException.of(1018, "dateFrom 不能晚于 dateTo");
        boolean includeSubs = !"false".equalsIgnoreCase(params.getOrDefault("includeSubcategories", "true"));
        return new Filter(dateFrom, dateTo, param(params, "ownerUserId"), param(params, "categoryId"),
                includeSubs, param(params, "tagId"), param(params, "accountId"), param(params, "assetId"));
    }

    private boolean matches(Map<String, Object> r, Filter f, Set<String> catSet) {
        String bd = Rows.str(r, "business_date");
        if (f.dateFrom != null && bd.compareTo(f.dateFrom) < 0) return false;
        if (f.dateTo != null && bd.compareTo(f.dateTo) > 0) return false;
        if (f.ownerUserId != null) {
            if ("public".equals(f.ownerUserId)) {
                if (Rows.str(r, "owner_user_id") != null) return false;
            } else if (!f.ownerUserId.equals(Rows.str(r, "owner_user_id"))) return false;
        }
        if (catSet != null && !catSet.contains(Rows.str(r, "category_id"))) return false;
        if (f.tagId != null) {
            boolean hit = false;
            for (Map<String, Object> t : JsonUtil.mapList(Rows.str(r, "tag_snapshots_json"))) {
                if (f.tagId.equals(String.valueOf(t.get("id")))) { hit = true; break; }
            }
            if (!hit) return false;
        }
        if (f.accountId != null) {
            if (!f.accountId.equals(Rows.str(r, "from_account_id")) && !f.accountId.equals(Rows.str(r, "to_account_id"))) return false;
        }
        if (f.assetId != null && !f.assetId.equals(Rows.str(r, "asset_id"))) return false;
        return true;
    }

    private List<Map<String, Object>> filteredRows(String ledgerId, Filter f) {
        Set<String> catSet = null;
        if (f.categoryId != null) {
            catSet = f.includeSubs ? lookup.categorySubtree(ledgerId, f.categoryId) : Set.of(f.categoryId);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : support.effectiveRows(ledgerId)) {
            String t = Rows.str(r, "business_type");
            if (!"income".equals(t) && !"expense".equals(t) && !"refund".equals(t)) continue;
            if (matches(r, f, catSet)) out.add(r);
        }
        return out;
    }

    private static String basisParam(Map<String, String> params) {
        String b = params.getOrDefault("expenseBasis", "cash");
        if (!"cash".equals(b) && !"accounting".equals(b)) throw ApiException.of(1005, "expenseBasis 非法");
        return b;
    }

    private static long accountingExpense(Map<String, Object> r) {
        if (Rows.str(r, "liability_id") != null) return Rows.lng(r, "interest_amount", 0);
        return Rows.lng(r, "amount", 0);
    }

    private static long principalEff(Map<String, Object> r) {
        Long pa = Rows.lng(r, "principal_amount");
        if (pa != null) return pa;
        return Rows.lng(r, "amount", 0) - Rows.lng(r, "interest_amount", 0);
    }

    private static boolean isBackfill(Map<String, Object> r) {
        return Core.dateOf(Rows.lng(r, "created_at", 0)).compareTo(Rows.str(r, "business_date")) > 0;
    }

    private static double round4(double v) {
        return Math.round(v * 10000d) / 10000d;
    }

    // ---------------- 首页 ----------------

    public Map<String, Object> home(String userId, String ledgerId, String month) {
        access.requireMember(userId, ledgerId);
        YearMonth ym;
        if (month == null || month.isBlank()) {
            ym = YearMonth.now(Core.ZONE);
        } else {
            if (!month.matches("^\\d{4}-(0[1-9]|1[0-2])$")) throw ApiException.of(1018, "month 格式须为 YYYY-MM");
            ym = YearMonth.parse(month);
        }
        String from = ym.atDay(1).format(Core.DATE_FMT);
        String to = ym.atEndOfMonth().format(Core.DATE_FMT);
        Filter f = new Filter(from, to, null, null, true, null, null, null);
        long income = 0, expense = 0, refund = 0, principal = 0, interest = 0, invLoss = 0;
        for (Map<String, Object> r : filteredRows(ledgerId, f)) {
            String t = Rows.str(r, "business_type");
            long amt = Rows.lng(r, "amount", 0);
            if ("income".equals(t)) income += amt;
            else if ("expense".equals(t)) {
                expense += amt;
                if (Rows.str(r, "liability_id") != null) {
                    principal += principalEff(r);
                    interest += Rows.lng(r, "interest_amount", 0);
                }
                if ("investment_loss".equals(Rows.str(r, "special_flag"))) invLoss += amt;
            } else if ("refund".equals(t)) refund += amt;
        }
        long net = income - (expense - refund);

        // 财产（首页口径：illiquid 排除 exclude_from_net_worth）
        long activeTotal = 0;
        for (Map<String, Object> a : db.query("SELECT id FROM account WHERE ledger_id=? AND deleted_seq=0 AND status<>'deleted'", ledgerId)) {
            activeTotal += support.accountBalance(ledgerId, Rows.str(a, "id"));
        }
        long illiquidTotal = 0;
        for (Map<String, Object> a : db.query(
                "SELECT id FROM asset WHERE ledger_id=? AND deleted_seq=0 AND status IN ('holding','matured') AND exclude_from_net_worth=0", ledgerId)) {
            long rc = support.assetRemainingCost(ledgerId, Rows.str(a, "id"));
            if (rc > 0) illiquidTotal += rc;
        }
        long liabilityTotal = 0;
        for (Map<String, Object> l : db.query("SELECT id FROM liability WHERE ledger_id=? AND deleted_seq=0", ledgerId)) {
            long rp = support.liabilityRemainingPrincipal(ledgerId, Rows.str(l, "id"));
            if (rp > 0) liabilityTotal += rp;
        }
        long totalAssets = activeTotal + illiquidTotal;
        Map<String, Object> property = new LinkedHashMap<>();
        property.put("activeTotal", activeTotal);
        property.put("illiquidTotal", illiquidTotal);
        property.put("liabilityTotal", liabilityTotal);
        property.put("netWorth", totalAssets - liabilityTotal);
        property.put("totalAssets", totalAssets);

        List<Map<String, Object>> activePendings = db.query(
                "SELECT * FROM pending WHERE ledger_id=? AND deleted_seq=0 AND status IN ('pending','frozen') ORDER BY business_date ASC, occurrence_no ASC", ledgerId);
        List<Map<String, Object>> pendings = new ArrayList<>();
        for (int i = 0; i < activePendings.size() && i < 5; i++) pendings.add(planService.pendingView(activePendings.get(i)));
        String soonLimit = Core.today().plusDays(7).format(Core.DATE_FMT);
        List<Map<String, Object>> dueSoon = new ArrayList<>();
        for (Map<String, Object> p : activePendings) {
            if (Rows.str(p, "business_date").compareTo(soonLimit) <= 0 && dueSoon.size() < 5) {
                dueSoon.add(planService.pendingView(p));
            }
        }

        List<Map<String, Object>> alerts = new ArrayList<>();
        String monthKey = ym.toString();
        for (Map<String, Object> b : db.query(
                "SELECT * FROM budget WHERE ledger_id=? AND period_type='month' AND period_key=? AND deleted_seq=0 ORDER BY direction, IFNULL(category_id,'')",
                ledgerId, monthKey)) {
            String direction = Rows.str(b, "direction");
            String categoryId = Rows.str(b, "category_id");
            Set<String> cats = categoryId == null ? null : lookup.categorySubtree(ledgerId, categoryId);
            long actual = 0;
            for (Map<String, Object> r : filteredRows(ledgerId, new Filter(from, to, null, null, true, null, null, null))) {
                String t = Rows.str(r, "business_type");
                if (categoryId != null && !cats.contains(Rows.str(r, "category_id"))) continue;
                if ("expense".equals(direction)) {
                    if ("expense".equals(t)) actual += Rows.lng(r, "amount", 0);
                    else if ("refund".equals(t)) actual -= Rows.lng(r, "amount", 0);
                } else if ("income".equals(t)) actual += Rows.lng(r, "amount", 0);
            }
            long budget = Rows.lng(b, "amount", 0);
            if (actual > budget) {
                String catName = null;
                if (categoryId != null) {
                    Map<String, Object> c = db.queryOne("SELECT name FROM category WHERE id=?", categoryId);
                    catName = Rows.str(c, "name");
                }
                Map<String, Object> a = new LinkedHashMap<>();
                a.put("categoryId", categoryId);
                a.put("categoryName", catName);
                a.put("budgetAmount", budget);
                a.put("actualAmount", actual);
                a.put("exceeded", true);
                alerts.add(a);
            }
        }

        List<Map<String, Object>> recent = new ArrayList<>();
        List<Map<String, Object>> eff = support.effectiveRows(ledgerId);
        eff.sort(Comparator.comparingInt((Map<String, Object> r) -> Rows.integer(r, "seq", 0)).reversed());
        for (int i = 0; i < eff.size() && i < 5; i++) recent.add(support.recordView(eff.get(i)));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("month", monthKey);
        out.put("income", income);
        out.put("expense", expense - refund);
        out.put("net", net);
        out.put("principalPortion", principal);
        out.put("interestPortion", interest);
        out.put("refundTotal", refund);
        out.put("investmentLoss", invLoss);
        out.put("property", property);
        out.put("pendingCount", activePendings.size());
        out.put("pendings", pendings);
        out.put("dueSoon", dueSoon);
        out.put("budgetAlerts", alerts);
        out.put("recentRecords", recent);
        out.put("generatedAt", Core.now());
        return out;
    }

    // ---------------- 汇总 ----------------

    public Map<String, Object> summary(String userId, String ledgerId, Map<String, String> params) {
        access.requireMember(userId, ledgerId);
        Filter f = parseFilter(ledgerId, params);
        String basis = basisParam(params);
        List<Map<String, Object>> rows = filteredRows(ledgerId, f);
        long income = 0, cash = 0, acc = 0, refund = 0, principal = 0, interest = 0, invLoss = 0;
        int recordCount = 0, backfill = 0;
        for (Map<String, Object> r : rows) {
            recordCount++;
            if (isBackfill(r)) backfill++;
            String t = Rows.str(r, "business_type");
            long amt = Rows.lng(r, "amount", 0);
            if ("income".equals(t)) income += amt;
            else if ("expense".equals(t)) {
                cash += amt;
                acc += accountingExpense(r);
                if (Rows.str(r, "liability_id") != null) {
                    principal += principalEff(r);
                    interest += Rows.lng(r, "interest_amount", 0);
                }
                if ("investment_loss".equals(Rows.str(r, "special_flag"))) invLoss += amt;
            } else if ("refund".equals(t)) {
                refund += amt;
            }
        }
        long expenseCash = cash - refund;
        long expenseAccounting = acc - refund;
        long expense = "accounting".equals(basis) ? expenseAccounting : expenseCash;
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> range = new LinkedHashMap<>();
        range.put("from", f.dateFrom);
        range.put("to", f.dateTo);
        out.put("range", range);
        out.put("expenseBasis", basis);
        out.put("income", income);
        out.put("expense", expense);
        out.put("net", income - expense);
        out.put("expenseCash", expenseCash);
        out.put("expenseAccounting", expenseAccounting);
        out.put("refundTotal", refund);
        out.put("principalPortion", principal);
        out.put("interestPortion", interest);
        out.put("investmentLoss", invLoss);
        out.put("recordCount", recordCount);
        out.put("backfillCount", backfill);
        return out;
    }

    // ---------------- 按类别 ----------------

    public Map<String, Object> byCategory(String userId, String ledgerId, Map<String, String> params) {
        access.requireMember(userId, ledgerId);
        Filter f = parseFilter(ledgerId, params);
        String direction = params.getOrDefault("direction", "expense");
        if (!"expense".equals(direction) && !"income".equals(direction)) throw ApiException.of(1005, "direction 非法");
        String basis = basisParam(params);
        List<Map<String, Object>> rows = filteredRows(ledgerId, f);
        Map<String, long[]> agg = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            String t = Rows.str(r, "business_type");
            String cid = Rows.str(r, "category_id");
            String key = cid == null ? "" : cid;
            long[] a = agg.computeIfAbsent(key, k -> new long[3]);
            if ("expense".equals(direction)) {
                if ("expense".equals(t)) {
                    a[0] += "accounting".equals(basis) ? accountingExpense(r) : Rows.lng(r, "amount", 0);
                    a[2]++;
                } else if ("refund".equals(t)) {
                    a[1] += Rows.lng(r, "amount", 0);
                    a[2]++;
                }
            } else if ("income".equals(t)) {
                a[0] += Rows.lng(r, "amount", 0);
                a[2]++;
            }
        }
        long total = 0;
        for (long[] a : agg.values()) total += "expense".equals(direction) ? a[0] - a[1] : a[0];
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map.Entry<String, long[]> e : agg.entrySet()) {
            String cid = e.getKey().isEmpty() ? null : e.getKey();
            long[] a = e.getValue();
            long net = "expense".equals(direction) ? a[0] - a[1] : a[0];
            String name = "未分类", path = "未分类", color = null;
            if (cid != null) {
                Map<String, Object> c = db.queryOne("SELECT name, color FROM category WHERE id=?", cid);
                if (c != null) {
                    name = Rows.str(c, "name");
                    color = Rows.str(c, "color");
                }
                path = lookup.categoryPath(ledgerId, cid);
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("categoryId", cid);
            item.put("name", name);
            item.put("path", path);
            item.put("color", color);
            item.put("direction", direction);
            item.put("amount", a[0]);
            item.put("refundAmount", a[1]);
            item.put("netAmount", net);
            item.put("ratio", total == 0 ? 0 : round4((double) net / total));
            item.put("recordCount", a[2]);
            items.add(item);
        }
        items.sort(Comparator.comparingLong((Map<String, Object> i) -> ((Number) i.get("netAmount")).longValue()).reversed()
                .thenComparing(i -> String.valueOf(i.get("name"))));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("direction", direction);
        out.put("expenseBasis", basis);
        out.put("total", total);
        out.put("items", items);
        return out;
    }

    // ---------------- 趋势 ----------------

    public Map<String, Object> trend(String userId, String ledgerId, Map<String, String> params) {
        access.requireMember(userId, ledgerId);
        Filter f = parseFilter(ledgerId, params);
        String granularity = params.getOrDefault("granularity", "month");
        if (!"month".equals(granularity) && !"day".equals(granularity)) throw ApiException.of(1018, "granularity 非法");
        String basis = basisParam(params);
        LocalDate start, end;
        if ("day".equals(granularity)) {
            if (f.dateFrom == null || f.dateTo == null) throw ApiException.of(1018, "按日趋势须提供 dateFrom 与 dateTo");
            start = LocalDate.parse(f.dateFrom);
            end = LocalDate.parse(f.dateTo);
            if (ChronoUnit.DAYS.between(start, end) + 1 > 366) throw ApiException.of(1018, "按日趋势跨度不能超过 366 天");
        } else {
            LocalDate today = Core.today();
            end = f.dateTo != null ? LocalDate.parse(f.dateTo) : today;
            start = f.dateFrom != null ? LocalDate.parse(f.dateFrom) : today.minusMonths(11).withDayOfMonth(1);
            long months = ChronoUnit.MONTHS.between(YearMonth.from(start), YearMonth.from(end)) + 1;
            if (months > 60) throw ApiException.of(1018, "按月趋势跨度不能超过 60 个月");
        }
        List<String> keys = new ArrayList<>();
        if ("day".equals(granularity)) {
            for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) keys.add(d.format(Core.DATE_FMT));
        } else {
            for (YearMonth m = YearMonth.from(start); !m.isAfter(YearMonth.from(end)); m = m.plusMonths(1)) keys.add(m.toString());
        }
        Map<String, long[]> buckets = new LinkedHashMap<>();
        for (String k : keys) buckets.put(k, new long[2]); // [income, expense]
        String fromStr = start.format(Core.DATE_FMT), toStr = end.format(Core.DATE_FMT);
        for (Map<String, Object> r : filteredRows(ledgerId, f)) {
            String bd = Rows.str(r, "business_date");
            if (bd.compareTo(fromStr) < 0 || bd.compareTo(toStr) > 0) continue;
            String key = "day".equals(granularity) ? bd : bd.substring(0, 7);
            long[] b = buckets.get(key);
            if (b == null) continue;
            String t = Rows.str(r, "business_type");
            if ("income".equals(t)) b[0] += Rows.lng(r, "amount", 0);
            else if ("expense".equals(t)) b[1] += "accounting".equals(basis) ? accountingExpense(r) : Rows.lng(r, "amount", 0);
            else if ("refund".equals(t)) b[1] -= Rows.lng(r, "amount", 0);
        }
        List<Map<String, Object>> points = new ArrayList<>();
        for (Map.Entry<String, long[]> e : buckets.entrySet()) {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("key", e.getKey());
            p.put("income", e.getValue()[0]);
            p.put("expense", e.getValue()[1]);
            p.put("net", e.getValue()[0] - e.getValue()[1]);
            points.add(p);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("granularity", granularity);
        out.put("expenseBasis", basis);
        out.put("points", points);
        return out;
    }

    // ---------------- 按人员 ----------------

    public Map<String, Object> byOwner(String userId, String ledgerId, Map<String, String> params) {
        access.requireMember(userId, ledgerId);
        Filter f = parseFilter(ledgerId, params);
        String basis = basisParam(params);
        Map<String, long[]> agg = new LinkedHashMap<>();
        for (Map<String, Object> r : filteredRows(ledgerId, f)) {
            String key = Rows.str(r, "owner_user_id") == null ? "" : Rows.str(r, "owner_user_id");
            long[] a = agg.computeIfAbsent(key, k -> new long[3]); // income, expense, count
            String t = Rows.str(r, "business_type");
            if ("income".equals(t)) a[0] += Rows.lng(r, "amount", 0);
            else if ("expense".equals(t)) {
                a[1] += "accounting".equals(basis) ? accountingExpense(r) : Rows.lng(r, "amount", 0);
                a[2]++;
            } else if ("refund".equals(t)) {
                a[1] -= Rows.lng(r, "amount", 0);
                a[2]++;
            }
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map.Entry<String, long[]> e : agg.entrySet()) {
            String uid = e.getKey().isEmpty() ? null : e.getKey();
            long[] a = e.getValue();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("ownerUserId", uid);
            item.put("ownerName", uid == null ? "公共支出" : lookup.userName(uid));
            item.put("income", a[0]);
            item.put("expense", a[1]);
            item.put("net", a[0] - a[1]);
            item.put("recordCount", a[2]);
            items.add(item);
        }
        items.sort(Comparator.comparingLong((Map<String, Object> i) -> ((Number) i.get("expense")).longValue()).reversed()
                .thenComparing(i -> String.valueOf(i.get("ownerName"))));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("expenseBasis", basis);
        out.put("items", items);
        return out;
    }

    // ---------------- 财产视图（完整口径） ----------------

    public Map<String, Object> property(String userId, String ledgerId) {
        access.requireMember(userId, ledgerId);
        long activeTotal = 0;
        List<Map<String, Object>> accounts = new ArrayList<>();
        for (Map<String, Object> a : db.query(
                "SELECT * FROM account WHERE ledger_id=? AND deleted_seq=0 AND status<>'deleted' ORDER BY created_at ASC", ledgerId)) {
            long bal = support.accountBalance(ledgerId, Rows.str(a, "id"));
            activeTotal += bal;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", Rows.str(a, "id"));
            m.put("name", Rows.str(a, "name"));
            m.put("type", Rows.str(a, "type"));
            m.put("balance", bal);
            accounts.add(m);
        }
        long illiquidTotal = 0;
        List<Map<String, Object>> assets = new ArrayList<>();
        for (Map<String, Object> a : db.query(
                "SELECT * FROM asset WHERE ledger_id=? AND deleted_seq=0 AND status IN ('holding','matured') ORDER BY created_at ASC", ledgerId)) {
            long rc = support.assetRemainingCost(ledgerId, Rows.str(a, "id"));
            if (rc <= 0) continue;
            illiquidTotal += rc;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", Rows.str(a, "id"));
            m.put("name", Rows.str(a, "name"));
            m.put("assetType", Rows.str(a, "asset_type"));
            m.put("remainingUnits", support.assetRemainingUnits(ledgerId, Rows.str(a, "id")));
            m.put("totalUnits", Rows.lng(a, "total_units"));
            m.put("remainingCost", rc);
            m.put("excludeFromNetWorth", Rows.bool(a, "exclude_from_net_worth"));
            assets.add(m);
        }
        long liabilityTotal = 0;
        List<Map<String, Object>> liabilities = new ArrayList<>();
        for (Map<String, Object> l : db.query(
                "SELECT * FROM liability WHERE ledger_id=? AND deleted_seq=0 ORDER BY created_at ASC", ledgerId)) {
            long rp = support.liabilityRemainingPrincipal(ledgerId, Rows.str(l, "id"));
            if (rp <= 0) continue;
            liabilityTotal += rp;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", Rows.str(l, "id"));
            m.put("name", Rows.str(l, "name"));
            m.put("liabilityType", Rows.str(l, "liability_type"));
            m.put("remainingPrincipal", rp);
            liabilities.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("activeTotal", activeTotal);
        out.put("accounts", accounts);
        out.put("illiquidTotal", illiquidTotal);
        out.put("assets", assets);
        out.put("liabilityTotal", liabilityTotal);
        out.put("liabilities", liabilities);
        out.put("netWorth", activeTotal + illiquidTotal - liabilityTotal);
        out.put("generatedAt", Core.now());
        return out;
    }

    // ---------------- 预算 vs 实际 ----------------

    private static LocalDate[] periodRange(String periodType, String periodKey) {
        if (periodType == null || !List.of("month", "year").contains(periodType)) throw ApiException.of(1014, "periodType 非法");
        if (periodKey == null) throw ApiException.of(1014, "periodKey 不能为空");
        if ("month".equals(periodType)) {
            if (!periodKey.matches("^\\d{4}-(0[1-9]|1[0-2])$")) throw ApiException.of(1014, "periodKey 须为 YYYY-MM");
            YearMonth ym = YearMonth.parse(periodKey);
            return new LocalDate[]{ym.atDay(1), ym.atEndOfMonth()};
        }
        if (!periodKey.matches("^\\d{4}$")) throw ApiException.of(1014, "periodKey 须为 YYYY");
        int year = Integer.parseInt(periodKey);
        return new LocalDate[]{LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31)};
    }

    private long actualForBudget(String ledgerId, String direction, String categoryId, LocalDate from, LocalDate to,
                                 List<Map<String, Object>> eff) {
        Set<String> cats = categoryId == null ? null : lookup.categorySubtree(ledgerId, categoryId);
        String fromS = from.format(Core.DATE_FMT), toS = to.format(Core.DATE_FMT);
        long total = 0;
        for (Map<String, Object> r : eff) {
            String bd = Rows.str(r, "business_date");
            if (bd.compareTo(fromS) < 0 || bd.compareTo(toS) > 0) continue;
            if (cats != null && !cats.contains(Rows.str(r, "category_id"))) continue;
            String t = Rows.str(r, "business_type");
            if ("expense".equals(direction)) {
                if ("expense".equals(t)) total += Rows.lng(r, "amount", 0);
                else if ("refund".equals(t)) total -= Rows.lng(r, "amount", 0);
            } else if ("income".equals(direction) && "income".equals(t)) {
                total += Rows.lng(r, "amount", 0);
            }
        }
        return total;
    }

    public Map<String, Object> budgetVsActual(String userId, String ledgerId, Map<String, String> params) {
        access.requireMember(userId, ledgerId);
        String periodType = param(params, "periodType");
        String periodKey = param(params, "periodKey");
        LocalDate[] range = periodRange(periodType, periodKey);
        String direction = param(params, "direction");
        if (direction != null && !List.of("income", "expense").contains(direction)) throw ApiException.of(1005, "direction 非法");
        List<Map<String, Object>> eff = support.effectiveRows(ledgerId);
        List<Map<String, Object>> budgets = direction == null
                ? db.query("SELECT * FROM budget WHERE ledger_id=? AND period_type=? AND period_key=? AND deleted_seq=0 ORDER BY direction, IFNULL(category_id,'')", ledgerId, periodType, periodKey)
                : db.query("SELECT * FROM budget WHERE ledger_id=? AND period_type=? AND period_key=? AND direction=? AND deleted_seq=0 ORDER BY IFNULL(category_id,'')", ledgerId, periodType, periodKey, direction);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> b : budgets) {
            String d = Rows.str(b, "direction");
            String cid = Rows.str(b, "category_id");
            long budget = Rows.lng(b, "amount", 0);
            long actual = actualForBudget(ledgerId, d, cid, range[0], range[1], eff);
            String catName = null, parentId = null;
            if (cid != null) {
                Map<String, Object> c = db.queryOne("SELECT name, parent_id FROM category WHERE id=?", cid);
                catName = Rows.str(c, "name");
                parentId = Rows.str(c, "parent_id");
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("budgetId", Rows.str(b, "id"));
            item.put("direction", d);
            item.put("categoryId", cid);
            item.put("categoryName", catName);
            item.put("parentCategoryId", parentId);
            item.put("budgetAmount", budget);
            item.put("actualAmount", actual);
            item.put("diff", actual - budget);
            item.put("ratio", budget > 0 ? round4((double) actual / budget) : null);
            item.put("exceeded", actual > budget);
            items.add(item);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("periodType", periodType);
        out.put("periodKey", periodKey);
        out.put("items", items);
        return out;
    }

    // ---------------- 配置事件 ----------------

    public Map<String, Object> events(String userId, String ledgerId, Map<String, String> params) {
        access.requireMember(userId, ledgerId);
        int page = 1, size = 20;
        try {
            if (param(params, "page") != null) page = Integer.parseInt(params.get("page"));
            if (param(params, "size") != null) size = Integer.parseInt(params.get("size"));
        } catch (Exception e) {
            throw ApiException.of(1018, "分页参数非法");
        }
        if (page < 1 || size < 1 || size > 100) throw ApiException.of(1018, "分页参数非法");
        StringBuilder where = new StringBuilder(" WHERE ledger_id=?");
        List<Object> args = new ArrayList<>();
        args.add(ledgerId);
        if (param(params, "targetType") != null) {
            where.append(" AND target_type=?");
            args.add(params.get("targetType"));
        }
        if (param(params, "targetId") != null) {
            where.append(" AND target_id=?");
            args.add(params.get("targetId"));
        }
        Long from = parseLongNullable(params.get("from"));
        Long to = parseLongNullable(params.get("to"));
        if (from != null && to != null && from > to) throw ApiException.of(1018, "from 不能晚于 to");
        if (from != null) {
            where.append(" AND created_at>=?");
            args.add(from);
        }
        if (to != null) {
            where.append(" AND created_at<=?");
            args.add(to);
        }
        long total = db.count("SELECT COUNT(*) FROM ledger_event" + where, args.toArray());
        List<Object> paged = new ArrayList<>(args);
        paged.add(size);
        paged.add((page - 1) * size);
        List<Map<String, Object>> rows = db.query(
                "SELECT * FROM ledger_event" + where + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?", paged.toArray());
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("id", Rows.str(r, "id"));
            v.put("action", Rows.str(r, "action"));
            v.put("actorUserId", Rows.str(r, "actor_user_id"));
            v.put("actorName", Rows.str(r, "actor_name_snapshot"));
            v.put("targetType", Rows.str(r, "target_type"));
            v.put("targetId", Rows.str(r, "target_id"));
            v.put("before", JsonUtil.parseMap(Rows.str(r, "before_json")));
            v.put("after", JsonUtil.parseMap(Rows.str(r, "after_json")));
            v.put("createdAt", Rows.lng(r, "created_at"));
            items.add(v);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", total);
        out.put("page", page);
        out.put("size", size);
        out.put("hasMore", page * size < total);
        return out;
    }

    private static Long parseLongNullable(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return Long.parseLong(s);
        } catch (Exception e) {
            throw ApiException.of(1018, "时间参数非法");
        }
    }

    // ---------------- 链校验 ----------------

    public Map<String, Object> verify(String userId, String ledgerId, Map<String, Object> raw) {
        access.requireMember(userId, ledgerId);
        Body b = Body.of(raw);
        Long fromSeq = b.optLong("fromSeq", "fromSeq");
        if (fromSeq == null) fromSeq = 1L;
        Map<String, Object> ledger = db.queryOne("SELECT * FROM ledger WHERE id=?", ledgerId);
        int headSeq = Rows.integer(ledger, "chain_head_seq", 0);
        String headHash = Rows.str(ledger, "chain_head_hash");
        if (fromSeq < 0 || fromSeq > headSeq) throw ApiException.of(1018, "fromSeq 超出范围");
        String genesis = Core.sha256Hex(ledgerId);
        List<Map<String, Object>> records = support.allRows(ledgerId);
        boolean ok = true;
        Integer firstBroken = null;
        String message = "链完整";

        if (headSeq == 0) {
            if (!genesis.equals(headHash)) {
                ok = false;
                firstBroken = 0;
                message = "链尾不一致";
            }
        } else {
            int start = fromSeq == 0 ? 1 : fromSeq.intValue();
            String expectedPrev;
            if (start == 1) {
                expectedPrev = genesis;
            } else {
                Map<String, Object> prevRow = db.queryOne("SELECT hash FROM record WHERE ledger_id=? AND seq=?", ledgerId, start - 1);
                if (prevRow == null) {
                    ok = false;
                    firstBroken = start;
                    message = "prev 断裂";
                    expectedPrev = null;
                } else {
                    expectedPrev = Rows.str(prevRow, "hash");
                }
            }
            int expectedSeq = start;
            String lastHash = null;
            int lastSeq = 0;
            for (Map<String, Object> r : records) {
                int seq = Rows.integer(r, "seq", 0);
                if (seq < start) continue;
                if (!ok) break;
                if (seq != expectedSeq) {
                    ok = false;
                    firstBroken = seq;
                    message = "记录缺失或序号不连续";
                    break;
                }
                String storedPrev = Rows.str(r, "prev_hash");
                String storedHash = Rows.str(r, "hash");
                if (!java.util.Objects.equals(storedPrev, expectedPrev)) {
                    ok = false;
                    firstBroken = seq;
                    message = "prev 断裂";
                    break;
                }
                RecordDraft d = RecordDraft.fromRow(r);
                String computed = RecordSupport.computeHash(seq, d, storedPrev);
                if (!computed.equals(storedHash)) {
                    ok = false;
                    firstBroken = seq;
                    message = "hash 不匹配";
                    break;
                }
                expectedPrev = storedHash;
                lastHash = storedHash;
                lastSeq = seq;
                expectedSeq++;
            }
            if (ok) {
                if (lastSeq != headSeq || lastHash == null || !lastHash.equals(headHash)) {
                    ok = false;
                    firstBroken = lastSeq == headSeq ? headSeq : lastSeq + 1;
                    message = "链尾不一致";
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", ok);
        out.put("checkedFromSeq", fromSeq);
        out.put("checkedToSeq", headSeq);
        out.put("totalRecords", records.size());
        out.put("headSeq", headSeq);
        out.put("headHash", headHash);
        out.put("firstBrokenSeq", firstBroken);
        out.put("message", message);
        out.put("verifiedAt", Core.now());
        return out;
    }
}
