package io.github.lemnum.finance.application.usecase;

import io.github.lemnum.finance.application.domain.ApiException;
import io.github.lemnum.finance.application.domain.Body;
import io.github.lemnum.finance.application.domain.Core;
import io.github.lemnum.finance.application.domain.RecordDraft;
import io.github.lemnum.finance.application.domain.Rows;
import io.github.lemnum.finance.application.port.BillFileReader;
import io.github.lemnum.finance.application.port.BillReadException;
import io.github.lemnum.finance.application.port.ImportRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 账单导入（微信支付 / 支付宝「个人对账」账单）：
 * 解析预览（不落库，草稿由客户端持有并编辑）→ 确认入账（整批一个事务，按账本分别推进链）。
 * 表结构与口径见 docs/api/import.md、docs/db/schema.md §4.15。
 */
@Service
public class ImportService {

    static final String ACT_EXPENSE = "expense";
    static final String ACT_INCOME = "income";
    static final String ACT_TRANSFER = "transfer";
    static final String ACT_REFUND = "refund";
    static final String ACT_SKIP = "skip";
    private static final Set<String> ACTIONS = Set.of(ACT_EXPENSE, ACT_INCOME, ACT_TRANSFER, ACT_REFUND, ACT_SKIP);
    private static final Set<String> RULE_TYPES = Set.of("account", "category", "owner", "skip");
    private static final Set<String> MATCH_FIELDS = Set.of("pay_method", "keyword");

    private final AccessService access;
    private final RecordSupport support;
    private final RecordService records;
    private final LookupSupport lookup;
    private final ImportRepository repo;
    private final BillFileReader reader;

    public ImportService(AccessService access, RecordSupport support, RecordService records, LookupSupport lookup,
                         ImportRepository repo, BillFileReader reader) {
        this.access = access;
        this.support = support;
        this.records = records;
        this.lookup = lookup;
        this.repo = repo;
        this.reader = reader;
    }

    // ======================= 预览 =======================

    /** 解析账单文件并返回预览草稿（不写库）。 */
    public Map<String, Object> preview(String userId, String ledgerId, String source, String fileName,
                                       byte[] content, String password) {
        AccessService.LedgerCtx ctx = access.requireLedger(userId, ledgerId, true, "record.write");
        if (!ImportSupport.validSource(source)) throw ApiException.of(1005, "source 须为 wechat 或 alipay");
        if (content == null || content.length == 0) throw ApiException.of(1032, "文件为空");
        if (content.length > 10 * 1024 * 1024) throw ApiException.of(1032, "文件不能超过 10MB");
        String safeName = fileName == null ? null : fileName.trim();
        Core.checkLen(safeName, 120, "文件名");

        List<ImportSupport.RawRow> rawRows;
        try {
            List<List<List<String>>> sheets = reader.read(content, safeName, password);
            rawRows = ImportSupport.parseSheets(sheets);
        } catch (BillReadException e) {
            throw ApiException.of(1032, e.getMessage());
        }
        if (rawRows.size() > ImportSupport.MAX_ROWS) {
            throw ApiException.of(1032, "单次最多导入 " + ImportSupport.MAX_ROWS + " 行，请按月导出后再导入");
        }

        Map<String, Target> targets = loadTargets(userId, ctx);
        Target entry = targets.get(ledgerId);
        String today = Core.todayStr();

        // 规则（入口账本；共享规则 + 自己的私有规则，同键私有优先）
        Map<String, String> accountRules = new HashMap<>();
        Map<String, String> ownerRules = new HashMap<>();
        Set<String> skipRules = new HashSet<>();
        List<Map<String, Object>> categoryRules = new ArrayList<>();
        for (Map<String, Object> r : repo.listRules(ledgerId, userId)) {
            String type = Rows.str(r, "rule_type");
            String field = Rows.str(r, "match_field");
            String mk = Rows.str(r, "match_key");
            String target = Rows.str(r, "target_id");
            if (mk == null || mk.isBlank()) continue;
            if ("account".equals(type) && "pay_method".equals(field)) {
                if (target != null && entry.accountById.containsKey(target)) accountRules.put(mk, target);
            } else if ("owner".equals(type) && "pay_method".equals(field)) {
                if (target == null || entry.memberName.containsKey(target)) ownerRules.put(mk, target);
            } else if ("skip".equals(type) && "pay_method".equals(field)) {
                skipRules.add(mk);
            } else if ("category".equals(type) && "keyword".equals(field)) {
                categoryRules.add(r);
            }
        }
        categoryRules.sort(Comparator.comparingInt((Map<String, Object> r) -> {
            String k = Rows.str(r, "match_key");
            return k == null ? 0 : k.length();
        }).reversed().thenComparingInt(r -> {
            String su = Rows.str(r, "scope_user_id");
            return su == null || su.isEmpty() ? 1 : 0; // 同等长度时私有规则优先于共享规则
        }));

        // 已导入行（去重）
        List<String> keys = new ArrayList<>();
        List<String> orderNos = new ArrayList<>();
        for (ImportSupport.RawRow r : rawRows) {
            keys.add(ImportSupport.externalKey(r, source));
            String no = ImportSupport.cleanNo(r.orderNo);
            if (!no.isEmpty()) orderNos.add(no);
        }
        Map<String, Map<String, Object>> existingByKey = new HashMap<>();
        for (Map<String, Object> it : repo.findItemsByKeys(ledgerId, source, keys)) {
            existingByKey.put(Rows.str(it, "external_key"), it);
        }
        Map<String, String> dbExpenseByNo = new HashMap<>();
        if (!orderNos.isEmpty()) {
            for (Map<String, Object> it : repo.findExpenseItemsByExternalNos(ledgerId, source, orderNos)) {
                String no = Rows.str(it, "external_no");
                if (no != null && Rows.str(it, "external_key") != null) dbExpenseByNo.putIfAbsent(no, Rows.str(it, "external_key"));
            }
        }

        String meName = access.displayName(access.user(userId));
        Set<String> seenKeys = new HashSet<>();
        Map<String, String> batchExpenseByNo = new HashMap<>();
        List<Map<String, Object>> items = new ArrayList<>();
        // 支付方式 → 建议账户（映射区展示用）
        Map<String, Map<String, Object>> payMethods = new LinkedHashMap<>();
        Map<String, String> payMethodSuggestion = new HashMap<>();

        for (ImportSupport.RawRow r : rawRows) {
            String key = ImportSupport.externalKey(r, source);
            String pmKey = r.payMethod == null ? "" : r.payMethod.trim();
            if (!payMethods.containsKey(pmKey)) {
                String sug = suggestAccount(entry, pmKey, accountRules);
                payMethodSuggestion.put(pmKey, sug);
                Map<String, Object> pv = new LinkedHashMap<>();
                pv.put("key", pmKey);
                pv.put("label", pmKey.isEmpty() ? "（未注明支付方式）" : pmKey);
                pv.put("count", 0);
                pv.put("accountId", sug);
                payMethods.put(pmKey, pv);
            }
            int cnt = ((Number) payMethods.get(pmKey).get("count")).intValue();
            payMethods.get(pmKey).put("count", cnt + 1);
        }

        for (ImportSupport.RawRow r : rawRows) {
            Map<String, Object> item = new LinkedHashMap<>();
            List<String> issues = new ArrayList<>();
            List<String> flags = new ArrayList<>();
            String key = ImportSupport.externalKey(r, source);
            String pmKey = r.payMethod == null ? "" : r.payMethod.trim();

            item.put("rowNo", r.rowNo);
            item.put("externalKey", key);
            item.put("externalNo", blankToNull(ImportSupport.cleanNo(r.orderNo)));
            item.put("date", r.date);
            item.put("dateTime", blankToNull(r.dateTimeRaw));
            item.put("amount", r.amount);
            item.put("payMethod", blankToNull(r.payMethod == null ? null : r.payMethod.trim()));
            item.put("counterparty", blankToNull(r.counterparty));
            item.put("goods", blankToNull(r.goods));
            item.put("platformType", blankToNull(r.type));
            item.put("platformCategory", blankToNull(r.platformCategory));
            item.put("status", blankToNull(r.status));
            item.put("ledgerId", ledgerId);
            item.put("categoryId", null);
            item.put("categoryName", null);
            item.put("fromAccountId", null);
            item.put("toAccountId", null);
            item.put("ownerUserId", null);
            item.put("ownerName", null);
            item.put("remark", defaultRemark(r));
            item.put("refundOfKey", null);

            boolean closed = ImportSupport.isClosedRow(r);
            boolean refund = !closed && ImportSupport.isRefundRow(r);
            String baseAction;
            if (closed) baseAction = ACT_SKIP;
            else if (refund) baseAction = ACT_REFUND;
            else if ("expense".equals(r.direction)) baseAction = ACT_EXPENSE;
            else if ("income".equals(r.direction)) baseAction = ACT_INCOME;
            else baseAction = ACT_TRANSFER;
            // 已入账 / 本批内重复的行不改判为规则跳过（保持「已入账/重复」语义）
            boolean dupInBatch = seenKeys.contains(key);
            Map<String, Object> priorRow = dupInBatch ? null : existingByKey.get(key);
            boolean alreadyBooked = dupInBatch || (priorRow != null && !ACT_SKIP.equals(Rows.str(priorRow, "action")));
            // 支付方式命中「默认跳过」规则：保留原方向的建议字段（origAction 等），用户可改回入账
            boolean skipByRule = !ACT_SKIP.equals(baseAction) && !alreadyBooked && skipRules.contains(pmKey);
            String action = skipByRule ? ACT_SKIP : baseAction;

            if (r.amount == null || r.amount <= 0) issues.add("amount");
            if (r.date == null) issues.add("date");

            if (ACT_SKIP.equals(baseAction)) {
                flags.add("closed");
            } else if (ACT_REFUND.equals(baseAction)) {
                String no = ImportSupport.cleanNo(r.orderNo);
                String origKey = null;
                if (!no.isEmpty()) {
                    if (batchExpenseByNo.containsKey(no)) origKey = batchExpenseByNo.get(no);
                    else if (dbExpenseByNo.containsKey(no)) origKey = dbExpenseByNo.get(no);
                }
                if (origKey == null) issues.add("refundUnmatched");
                item.put("refundOfKey", origKey);
                // 退款继承原单：类别/归属人/入账账户留空即继承
            } else {
                String ownerId = userId;
                String ownerName = meName;
                if (ownerRules.containsKey(pmKey)) {
                    ownerId = ownerRules.get(pmKey);
                    ownerName = ownerId == null ? null : entry.memberName.get(ownerId);
                }
                item.put("ownerUserId", ownerId);
                item.put("ownerName", ownerName);

                if (ACT_EXPENSE.equals(baseAction)) {
                    String from = suggestAccount(entry, pmKey, accountRules);
                    item.put("fromAccountId", from);
                    if (from == null) issues.add("fromAccount");
                    String cat = suggestCategory(entry, "expense", r, source, categoryRules);
                    item.put("categoryId", cat);
                    item.put("categoryName", entry.leafPath(cat));
                    if (cat == null) issues.add("category");
                    if (!skipByRule && r.date != null && r.date.compareTo(today) <= 0 && issues.isEmpty()) {
                        String no = ImportSupport.cleanNo(r.orderNo);
                        if (!no.isEmpty()) batchExpenseByNo.putIfAbsent(no, key);
                    }
                } else if (ACT_INCOME.equals(baseAction)) {
                    String to = suggestAccount(entry, pmKey, accountRules);
                    item.put("toAccountId", to);
                    if (to == null) issues.add("toAccount");
                    String cat = suggestCategory(entry, "income", r, source, categoryRules);
                    item.put("categoryId", cat);
                    item.put("categoryName", entry.leafPath(cat));
                    if (cat == null) issues.add("category");
                } else { // transfer（中性交易：还款 / 存取 / 提现 / 理财买卖等 → 账户间转账）
                    String from = suggestAccount(entry, pmKey, accountRules);
                    String to = suggestTransferTarget(entry, r, from);
                    if (from == null) issues.add("fromAccount");
                    if (to == null) {
                        issues.add("toAccount");
                    } else if (to.equals(from)) {
                        issues.add("toAccount");
                        to = null;
                    }
                    item.put("fromAccountId", from);
                    item.put("toAccountId", to);
                }
            }

            if (r.date != null) {
                if (r.date.compareTo(entry.createdDate) < 0) issues.add("beforeLedger");
                if (r.date.compareTo(today) > 0) issues.add("future");
            }

            if (skipByRule) {
                // 规则跳过只看金额/日期类问题，不因缺账户/类别被判「有问题」
                issues.removeIf(x -> !"amount".equals(x) && !"date".equals(x));
                flags.add("ruleSkip");
            }

            if (dupInBatch) {
                flags.add("duplicate");
            } else if (priorRow != null) {
                if (ACT_SKIP.equals(Rows.str(priorRow, "action"))) flags.add("prevSkipped");
                else flags.add("duplicate");
            }
            seenKeys.add(key);
            if (!ACT_REFUND.equals(baseAction) && ImportSupport.hasRefundStatus(r)) flags.add("refundedHint");

            item.put("action", action);
            item.put("origAction", baseAction);
            item.put("issues", issues);
            item.put("flags", flags);
            item.put("included", issues.isEmpty() && !flags.contains("duplicate") && !flags.contains("prevSkipped")
                    && !ACT_SKIP.equals(action));
            items.add(item);
        }

        // 汇总
        Map<String, Object> stats = new LinkedHashMap<>();
        int included = 0, blocked = 0, duplicateCnt = 0, expenseCnt = 0, incomeCnt = 0, transferCnt = 0, refundCnt = 0, skipCnt = 0;
        long expenseSum = 0, incomeSum = 0;
        for (Map<String, Object> it : items) {
            if (Boolean.TRUE.equals(it.get("included"))) {
                included++;
                Long amt = (Long) it.get("amount");
                String act = String.valueOf(it.get("action"));
                if (ACT_EXPENSE.equals(act)) { expenseCnt++; if (amt != null) expenseSum += amt; }
                else if (ACT_INCOME.equals(act)) { incomeCnt++; if (amt != null) incomeSum += amt; }
                else if (ACT_TRANSFER.equals(act)) transferCnt++;
                else if (ACT_REFUND.equals(act)) refundCnt++;
            }
            if (!((List<?>) it.get("issues")).isEmpty()) blocked++;
            if (((List<?>) it.get("flags")).contains("duplicate")) duplicateCnt++;
            if (ACT_SKIP.equals(it.get("action"))) skipCnt++;
        }
        stats.put("total", items.size());
        stats.put("included", included);
        stats.put("blocked", blocked);
        stats.put("duplicate", duplicateCnt);
        stats.put("expenseCount", expenseCnt);
        stats.put("incomeCount", incomeCnt);
        stats.put("transferCount", transferCnt);
        stats.put("refundCount", refundCnt);
        stats.put("skipCount", skipCnt);
        stats.put("expenseTotal", expenseSum);
        stats.put("incomeTotal", incomeSum);

        List<Map<String, Object>> targetViews = new ArrayList<>();
        for (Target t : targets.values()) targetViews.add(t.view());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("entryLedgerId", ledgerId);
        out.put("source", source);
        out.put("fileName", safeName);
        out.put("today", today);
        out.put("targets", targetViews);
        out.put("payMethods", new ArrayList<>(payMethods.values()));
        out.put("stats", stats);
        out.put("items", items);
        return out;
    }

    // ======================= 入账 =======================

    /** 确认入账：整批一个事务；每行按目标账本校验后追加 normal 流水（不改动既有流水）。 */
    @Transactional
    public Map<String, Object> commit(String userId, String ledgerId, Map<String, Object> rawBody) {
        AccessService.LedgerCtx entryCtx = access.requireLedger(userId, ledgerId, true, "record.write");
        Body b = Body.of(rawBody);
        String source = b.optStr("source");
        if (!ImportSupport.validSource(source)) throw ApiException.of(1005, "source 须为 wechat 或 alipay");
        String fileName = b.optStr("fileName");
        Core.checkLen(fileName, 120, "文件名");
        List<Object> rawItems = b.optList("items", "items");
        if (rawItems == null || rawItems.isEmpty()) throw ApiException.of(1001, "items 不能为空");
        if (rawItems.size() > ImportSupport.MAX_ROWS) {
            throw ApiException.of(1032, "单次最多导入 " + ImportSupport.MAX_ROWS + " 行");
        }

        Map<String, AccessService.LedgerCtx> ctxs = new HashMap<>();
        ctxs.put(ledgerId, entryCtx);
        Map<String, String> opIds = new HashMap<>();
        Map<String, Map<String, String>> committed = new HashMap<>();
        Set<String> seenKeys = new HashSet<>();
        List<Map<String, Object>> pending = new ArrayList<>();
        List<PendingRefund> refunds = new ArrayList<>();
        int imported = 0, skipped = 0, duplicate = 0;
        Map<String, int[]> perLedger = new LinkedHashMap<>();
        perLedger.computeIfAbsent(ledgerId, k -> new int[3]);

        // 第一遍：支出 / 收入 / 转账 / 跳过
        for (int i = 0; i < rawItems.size(); i++) {
            int rowNo = i + 1;
            Map<String, Object> m = asMap(rawItems.get(i), rowNo);
            String targetLedger = strOrNull(m.get("ledgerId"));
            if (targetLedger == null || targetLedger.isBlank()) targetLedger = ledgerId;
            AccessService.LedgerCtx tctx = ctxFor(ctxs, userId, targetLedger, rowNo);
            String key = strOrNull(m.get("externalKey"));
            if (key == null || key.isBlank()) throw ApiException.of(1001, "第 " + rowNo + " 行：externalKey 不能为空");
            Core.checkLen(key, 200, "externalKey");
            String action = strOrNull(m.get("action"));
            if (action == null || !ACTIONS.contains(action)) {
                throw ApiException.of(1005, "第 " + rowNo + " 行：action 非法");
            }
            if (!seenKeys.add(targetLedger + "|" + key)) {
                duplicate++;
                bump(perLedger, targetLedger, 2);
                continue;
            }
            Map<String, Object> prior = repo.findItemByKey(targetLedger, source, key);
            if (prior != null && !ACT_SKIP.equals(Rows.str(prior, "action"))) {
                duplicate++;
                bump(perLedger, targetLedger, 2);
                continue;
            }
            String externalNo = blankToNull(strOrNull(m.get("externalNo")));
            String date = blankToNull(strOrNull(m.get("date")));
            Long amount = parseAmountField(m.get("amount"), rowNo);

            if (ACT_SKIP.equals(action)) {
                skipped++;
                bump(perLedger, targetLedger, 1);
                pending.add(pendingRow(prior, targetLedger, source, key, externalNo, ACT_SKIP, null, date, amount));
                continue;
            }
            if (ACT_REFUND.equals(action)) {
                refunds.add(new PendingRefund(rowNo, m, targetLedger, tctx, key, externalNo, date, amount, prior));
                continue;
            }
            try {
                RecordDraft d = records.buildImportDraft(tctx, userId, action,
                        importValues(action, m, date, amount, rowNo), opId(opIds, targetLedger));
                Map<String, Object> row = support.append(targetLedger, d);
                String logicalId = Rows.str(row, "logical_record_id");
                committed.computeIfAbsent(targetLedger, k -> new HashMap<>()).put(key, logicalId);
                imported++;
                bump(perLedger, targetLedger, 0);
                pending.add(pendingRow(prior, targetLedger, source, key, externalNo, action, logicalId, date, amount));
            } catch (ApiException e) {
                throw ApiException.of(e.code(), "第 " + rowNo + " 行：" + e.getMessage());
            }
        }

        // 第二遍：退款（依赖原单已入账：本批先写的支出，或账本内已导入的支出）
        for (PendingRefund rf : refunds) {
            Map<String, Object> m = rf.item;
            try {
                String origKey = strOrNull(m.get("refundOfKey"));
                if (origKey == null || origKey.isBlank()) {
                    throw ApiException.of(1010, "退款行缺少关联原单");
                }
                String origLogical = committed.getOrDefault(rf.ledgerId, Map.of()).get(origKey);
                if (origLogical == null) {
                    Map<String, Object> origItem = repo.findItemByKey(rf.ledgerId, source, origKey);
                    if (origItem != null && !ACT_SKIP.equals(Rows.str(origItem, "action"))) {
                        origLogical = Rows.str(origItem, "record_logical_id");
                    }
                }
                if (origLogical == null) throw ApiException.of(1010, "退款行找不到关联的原支出");
                if (rf.amount == null) throw ApiException.of(1001, "退款金额不能为空");
                if (rf.date == null) throw ApiException.of(1003, "业务日期不能为空");
                Map<String, Object> values = new LinkedHashMap<>();
                values.put("amount", rf.amount);
                values.put("businessDate", rf.date);
                values.put("remark", blankToNull(strOrNull(m.get("remark"))));
                String ownerId = blankToNull(strOrNull(m.get("ownerUserId")));
                if (ownerId != null) values.put("ownerUserId", ownerId);
                String toAccountId = blankToNull(strOrNull(m.get("toAccountId")));
                if (toAccountId != null) values.put("toAccountId", toAccountId);
                String catId = blankToNull(strOrNull(m.get("categoryId")));
                if (catId != null) values.put("categoryId", catId);
                RecordDraft d = records.buildImportRefundDraft(rf.ctx, userId, origLogical, values,
                        opId(opIds, rf.ledgerId));
                Map<String, Object> row = support.append(rf.ledgerId, d);
                String logicalId = Rows.str(row, "logical_record_id");
                committed.computeIfAbsent(rf.ledgerId, k -> new HashMap<>()).put(rf.key, logicalId);
                imported++;
                bump(perLedger, rf.ledgerId, 0);
                pending.add(pendingRow(rf.prior, rf.ledgerId, source, rf.key, rf.externalNo, ACT_REFUND, logicalId,
                        rf.date, rf.amount));
            } catch (ApiException e) {
                throw ApiException.of(e.code(), "第 " + rf.rowNo + " 行：" + e.getMessage());
            }
        }

        // 记忆规则（lenient：非法条目忽略，不影响已入账）
        List<Object> remember = b.optList("remember", "remember");
        if (remember != null) {
            for (Object o : remember) {
                if (!(o instanceof Map<?, ?> mm)) continue;
                Map<String, Object> rm = copyMap(mm);
                String rLedger = strOrNull(rm.get("ledgerId"));
                if (rLedger == null || rLedger.isBlank()) rLedger = ledgerId;
                try {
                    AccessService.LedgerCtx rctx = ctxFor(ctxs, userId, rLedger, 0);
                    saveRuleInternal(rctx, userId, rm, true);
                } catch (ApiException ignored) {
                    // 记忆规则失败不阻塞入账
                }
            }
        }

        // 批次与明细留痕
        long now = Core.now();
        String batchId = Core.ulid();
        String pStart = null, pEnd = null;
        for (Map<String, Object> it : pending) {
            Object d = it.get("businessDate");
            if (d == null) continue;
            String ds = String.valueOf(d);
            if (pStart == null || ds.compareTo(pStart) < 0) pStart = ds;
            if (pEnd == null || ds.compareTo(pEnd) > 0) pEnd = ds;
        }
        repo.insertBatch(batchId, ledgerId, source, fileName, pStart, pEnd, rawItems.size(), imported, skipped,
                duplicate, userId, access.displayName(access.user(userId)), now);
        for (Map<String, Object> it : pending) {
            String priorId = (String) it.get("priorId");
            if (priorId != null) {
                repo.updateItem(priorId, batchId, (String) it.get("action"), (String) it.get("logicalId"),
                        (String) it.get("businessDate"), (Long) it.get("amount"), now);
            } else {
                repo.insertItem(Core.ulid(), batchId, (String) it.get("ledgerId"), source,
                        (String) it.get("externalKey"), (String) it.get("externalNo"), (String) it.get("action"),
                        (String) it.get("logicalId"), (String) it.get("businessDate"), (Long) it.get("amount"), now);
            }
        }

        List<Map<String, Object>> results = new ArrayList<>();
        for (Map.Entry<String, int[]> e : perLedger.entrySet()) {
            int[] c = e.getValue();
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("ledgerId", e.getKey());
            r.put("imported", c[0]);
            r.put("skipped", c[1]);
            r.put("duplicate", c[2]);
            results.add(r);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("batchId", batchId);
        out.put("total", rawItems.size());
        out.put("imported", imported);
        out.put("skipped", skipped);
        out.put("duplicate", duplicate);
        out.put("results", results);
        return out;
    }

    // ======================= 规则 CRUD =======================

    public List<Map<String, Object>> listRules(String userId, String ledgerId) {
        access.requireMember(userId, ledgerId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : repo.listRules(ledgerId, userId)) out.add(ruleView(ledgerId, r));
        return out;
    }

    @Transactional
    public Map<String, Object> saveRule(String userId, String ledgerId, Map<String, Object> rawBody) {
        AccessService.LedgerCtx ctx = access.requireLedger(userId, ledgerId, true, "record.write");
        Map<String, Object> saved = saveRuleInternal(ctx, userId, rawBody, false);
        return ruleView(ledgerId, saved);
    }

    @Transactional
    public void deleteRule(String userId, String ledgerId, String ruleId) {
        access.requireLedger(userId, ledgerId, true, "record.write");
        Map<String, Object> existing = repo.findRuleById(ledgerId, ruleId);
        if (existing == null) throw ApiException.of(4006, "规则不存在");
        String scopeUser = Rows.str(existing, "scope_user_id");
        // 他人的私有规则不暴露存在性：与「不存在」同样返回 4006
        if (scopeUser != null && !scopeUser.isEmpty() && !scopeUser.equals(userId)) {
            throw ApiException.of(4006, "规则不存在");
        }
        if (repo.deleteRule(ledgerId, ruleId) == 0) throw ApiException.of(4006, "规则不存在");
    }

    private Map<String, Object> saveRuleInternal(AccessService.LedgerCtx ctx, String userId, Map<String, Object> raw,
                                                 boolean lenient) {
        String ledgerId = ctx.ledgerId();
        String ruleType = blankToNull(strOrNull(raw.get("ruleType")));
        String matchField = blankToNull(strOrNull(raw.get("matchField")));
        String matchKey = blankToNull(strOrNull(raw.get("matchKey")));
        String targetId = blankToNull(strOrNull(raw.get("targetId")));
        if (ruleType == null || !RULE_TYPES.contains(ruleType)) throw ApiException.of(1005, "ruleType 非法");
        if (matchField == null || !MATCH_FIELDS.contains(matchField)) throw ApiException.of(1005, "matchField 非法");
        if ("account".equals(ruleType) && !"pay_method".equals(matchField)) {
            throw ApiException.of(1005, "账户规则须按支付方式匹配");
        }
        if ("category".equals(ruleType) && !"keyword".equals(matchField)) {
            throw ApiException.of(1005, "类别规则须按关键词匹配");
        }
        if ("skip".equals(ruleType) && !"pay_method".equals(matchField)) {
            throw ApiException.of(1005, "跳过规则须按支付方式匹配");
        }
        if (matchKey == null) throw ApiException.of(1001, "matchKey 不能为空");
        Core.checkLen(matchKey, 64, "matchKey");
        matchKey = matchKey.trim();
        if (matchKey.isEmpty()) throw ApiException.of(1001, "matchKey 不能为空");
        String scope = blankToNull(strOrNull(raw.get("scope")));
        if (scope == null) scope = "shared";
        if (!"shared".equals(scope) && !"private".equals(scope)) {
            throw ApiException.of(1005, "scope 须为 shared 或 private");
        }
        String scopeUserId = "private".equals(scope) ? userId : "";

        if ("account".equals(ruleType)) {
            if (targetId == null) throw ApiException.of(1001, "targetId 不能为空");
            lookupAccount(ledgerId, targetId);
        } else if ("category".equals(ruleType)) {
            if (targetId == null) throw ApiException.of(1001, "targetId 不能为空");
            lookupCategory(ledgerId, targetId);
        } else if ("skip".equals(ruleType)) {
            if (targetId != null) throw ApiException.of(1005, "跳过规则不接受 targetId");
        } else if (targetId != null) {
            lookupMember(ledgerId, targetId);
        }

        long now = Core.now();
        Map<String, Object> existing = repo.findRule(ledgerId, ruleType, matchField, matchKey, scopeUserId);
        String id;
        if (existing != null) {
            id = Rows.str(existing, "id");
            repo.updateRule(id, targetId, now);
        } else {
            id = Core.ulid();
            try {
                repo.insertRule(id, ledgerId, ruleType, matchField, matchKey, targetId, scopeUserId, userId, now);
            } catch (RuntimeException e) {
                if (!lenient) throw ApiException.of(5002, "规则已存在");
                Map<String, Object> again = repo.findRule(ledgerId, ruleType, matchField, matchKey, scopeUserId);
                if (again == null) throw ApiException.of(5002, "规则已存在");
                id = Rows.str(again, "id");
                repo.updateRule(id, targetId, now);
            }
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("ledger_id", ledgerId);
        row.put("rule_type", ruleType);
        row.put("match_field", matchField);
        row.put("match_key", matchKey);
        row.put("target_id", targetId);
        row.put("scope_user_id", scopeUserId);
        return row;
    }

    private Map<String, Object> ruleView(String ledgerId, Map<String, Object> r) {
        String type = Rows.str(r, "rule_type");
        String targetId = Rows.str(r, "target_id");
        String targetName = null;
        if (targetId != null) {
            try {
                if ("account".equals(type)) targetName = Rows.str(lookupAccount(ledgerId, targetId), "name");
                else if ("category".equals(type)) targetName = Rows.str(lookupCategory(ledgerId, targetId), "name");
                else targetName = Rows.str(lookupMember(ledgerId, targetId), "name");
            } catch (ApiException ignored) {
                targetName = null;
            }
        }
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", Rows.str(r, "id"));
        v.put("ruleType", type);
        v.put("matchField", Rows.str(r, "match_field"));
        v.put("matchKey", Rows.str(r, "match_key"));
        v.put("targetId", targetId);
        v.put("targetName", targetName);
        String scopeUser = Rows.str(r, "scope_user_id");
        v.put("scope", scopeUser == null || scopeUser.isEmpty() ? "shared" : "private");
        return v;
    }

    private Map<String, Object> lookupAccount(String ledgerId, String accountId) {
        return lookup.activeAccount(ledgerId, accountId);
    }

    private Map<String, Object> lookupCategory(String ledgerId, String categoryId) {
        return lookup.category(ledgerId, categoryId, true);
    }

    private Map<String, Object> lookupMember(String ledgerId, String userId) {
        Map<String, Object> u = lookup.memberUser(ledgerId, userId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", access.displayName(u));
        return out;
    }

    // ======================= 内部工具 =======================

    private static final class PendingRefund {
        final int rowNo;
        final Map<String, Object> item;
        final String ledgerId;
        final AccessService.LedgerCtx ctx;
        final String key;
        final String externalNo;
        final String date;
        final Long amount;
        final Map<String, Object> prior;

        PendingRefund(int rowNo, Map<String, Object> item, String ledgerId, AccessService.LedgerCtx ctx, String key,
                      String externalNo, String date, Long amount, Map<String, Object> prior) {
            this.rowNo = rowNo;
            this.item = item;
            this.ledgerId = ledgerId;
            this.ctx = ctx;
            this.key = key;
            this.externalNo = externalNo;
            this.date = date;
            this.amount = amount;
            this.prior = prior;
        }
    }

    private Map<String, Object> pendingRow(Map<String, Object> prior, String ledgerId, String source, String key,
                                           String externalNo, String action, String logicalId, String date, Long amount) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("priorId", prior == null ? null : Rows.str(prior, "id"));
        r.put("ledgerId", ledgerId);
        r.put("externalKey", key);
        r.put("externalNo", externalNo);
        r.put("action", action);
        r.put("logicalId", logicalId);
        r.put("businessDate", date);
        r.put("amount", amount);
        return r;
    }

    private Map<String, Object> importValues(String action, Map<String, Object> m, String date, Long amount, int rowNo) {
        if (amount == null) throw ApiException.of(1001, "amount 不能为空");
        if (date == null) throw ApiException.of(1003, "业务日期不能为空");
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("amount", amount);
        v.put("businessDate", date);
        v.put("ownerUserId", blankToNull(strOrNull(m.get("ownerUserId"))));
        v.put("remark", blankToNull(strOrNull(m.get("remark"))));
        if (ACT_EXPENSE.equals(action)) {
            v.put("categoryId", blankToNull(strOrNull(m.get("categoryId"))));
            v.put("fromAccountId", blankToNull(strOrNull(m.get("fromAccountId"))));
            v.put("toAccountId", null);
            v.put("transferKind", null);
        } else if (ACT_INCOME.equals(action)) {
            v.put("categoryId", blankToNull(strOrNull(m.get("categoryId"))));
            v.put("fromAccountId", null);
            v.put("toAccountId", blankToNull(strOrNull(m.get("toAccountId"))));
            v.put("transferKind", null);
        } else {
            v.put("categoryId", null);
            v.put("transferKind", "account_account");
            v.put("fromAccountId", blankToNull(strOrNull(m.get("fromAccountId"))));
            v.put("toAccountId", blankToNull(strOrNull(m.get("toAccountId"))));
        }
        return v;
    }

    private static Long parseAmountField(Object o, int rowNo) {
        if (o == null) return null;
        if (o instanceof Number n) {
            double dv = n.doubleValue();
            if (dv != Math.rint(dv)) throw ApiException.of(1002, "第 " + rowNo + " 行：金额须为整数分");
            return n.longValue();
        }
        throw ApiException.of(1001, "第 " + rowNo + " 行：金额格式错误");
    }

    private AccessService.LedgerCtx ctxFor(Map<String, AccessService.LedgerCtx> ctxs, String userId, String ledgerId,
                                           int rowNo) {
        AccessService.LedgerCtx c = ctxs.get(ledgerId);
        if (c != null) return c;
        try {
            c = access.requireLedger(userId, ledgerId, true, "record.write");
        } catch (ApiException e) {
            throw ApiException.of(e.code(), (rowNo > 0 ? "第 " + rowNo + " 行：" : "") + e.getMessage());
        }
        ctxs.put(ledgerId, c);
        return c;
    }

    private static String opId(Map<String, String> opIds, String ledgerId) {
        return opIds.computeIfAbsent(ledgerId, k -> Core.ulid());
    }

    private static void bump(Map<String, int[]> perLedger, String ledgerId, int idx) {
        perLedger.computeIfAbsent(ledgerId, k -> new int[3])[idx]++;
    }

    private Map<String, Object> asMap(Object o, int rowNo) {
        if (!(o instanceof Map<?, ?> m)) throw ApiException.of(1001, "第 " + rowNo + " 行：格式错误");
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : m.entrySet()) out.put(String.valueOf(e.getKey()), e.getValue());
        return out;
    }

    private static Map<String, Object> copyMap(Map<?, ?> m) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : m.entrySet()) out.put(String.valueOf(e.getKey()), e.getValue());
        return out;
    }

    private static String strOrNull(Object o) {
        if (o == null) return null;
        if (o instanceof String s) return s;
        if (o instanceof Number n) return String.valueOf(n.longValue());
        return String.valueOf(o);
    }

    private static String blankToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String defaultRemark(ImportSupport.RawRow r) {
        String g = blankToNull(r.goods);
        String c = blankToNull(r.counterparty);
        String remark = g != null ? g : c;
        if (remark == null) remark = blankToNull(r.type);
        if (remark != null && remark.length() > 200) remark = remark.substring(0, 200);
        return remark;
    }

    // ---------- 目标账本与账本内主数据 ----------

    private static final class Target {
        String id;
        String name;
        String createdDate;
        boolean entry;
        final List<Map<String, Object>> accounts = new ArrayList<>();
        final Map<String, Map<String, Object>> accountById = new HashMap<>();
        final List<Map<String, Object>> members = new ArrayList<>();
        final Map<String, String> memberName = new HashMap<>();
        final Map<String, List<Map<String, Object>>> leaves = new LinkedHashMap<>();
        final Map<String, Map<String, Object>> leafById = new HashMap<>();

        String leafPath(String id) {
            if (id == null) return null;
            Map<String, Object> l = leafById.get(id);
            return l == null ? null : Rows.str(l, "path");
        }

        Map<String, Object> view() {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("id", id);
            v.put("name", name);
            v.put("createdDate", createdDate);
            v.put("isEntry", entry);
            v.put("accounts", accounts);
            v.put("members", members);
            Map<String, Object> cats = new LinkedHashMap<>();
            cats.put("income", leaves.getOrDefault("income", List.of()));
            cats.put("expense", leaves.getOrDefault("expense", List.of()));
            v.put("categories", cats);
            return v;
        }
    }

    private Map<String, Target> loadTargets(String userId, AccessService.LedgerCtx entryCtx) {
        Map<String, Target> out = new LinkedHashMap<>();
        Target entry = buildTarget(entryCtx, true);
        out.put(entry.id, entry);
        for (Map<String, Object> l : repo.listLedgersOfMember(userId)) {
            String id = Rows.str(l, "id");
            if (id == null || out.containsKey(id)) continue;
            try {
                AccessService.LedgerCtx c = access.requireLedger(userId, id, true, "record.write");
                out.put(id, buildTarget(c, false));
            } catch (ApiException ignored) {
                // 无记账权 / 已归档的账本不进候选
            }
        }
        return out;
    }

    private Target buildTarget(AccessService.LedgerCtx ctx, boolean entry) {
        Target t = new Target();
        t.id = ctx.ledgerId();
        t.name = Rows.str(ctx.ledger(), "name");
        t.createdDate = Core.dateOf(Rows.lng(ctx.ledger(), "created_at", 0));
        t.entry = entry;

        for (Map<String, Object> a : repo.listAccounts(t.id)) {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("id", Rows.str(a, "id"));
            v.put("name", Rows.str(a, "name"));
            v.put("tailNo", Rows.str(a, "tail_no"));
            t.accounts.add(v);
            t.accountById.put(Rows.str(a, "id"), a);
        }
        for (Map<String, Object> m : repo.listMembers(t.id)) {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("userId", Rows.str(m, "user_id"));
            v.put("name", Rows.str(m, "name"));
            t.members.add(v);
            t.memberName.put(Rows.str(m, "user_id"), Rows.str(m, "name"));
        }
        List<Map<String, Object>> cats = repo.listCategories(t.id);
        Map<String, Map<String, Object>> byId = new HashMap<>();
        Set<String> parents = new HashSet<>();
        for (Map<String, Object> c : cats) {
            byId.put(Rows.str(c, "id"), c);
            String pid = Rows.str(c, "parent_id");
            if (pid != null) parents.add(pid);
        }
        t.leaves.put("income", new ArrayList<>());
        t.leaves.put("expense", new ArrayList<>());
        for (Map<String, Object> c : cats) {
            String id = Rows.str(c, "id");
            if (parents.contains(id)) continue; // 非末级不作为候选
            String dir = Rows.str(c, "direction");
            List<String> names = new ArrayList<>();
            String cur = id;
            int guard = 0;
            while (cur != null && guard++ < 10) {
                Map<String, Object> node = byId.get(cur);
                if (node == null) break;
                names.add(0, Rows.str(node, "name"));
                cur = Rows.str(node, "parent_id");
            }
            Map<String, Object> leaf = new LinkedHashMap<>();
            leaf.put("id", id);
            leaf.put("name", Rows.str(c, "name"));
            leaf.put("path", String.join("/", names));
            leaf.put("direction", dir);
            t.leaves.computeIfAbsent(dir, k -> new ArrayList<>()).add(leaf);
            t.leafById.put(id, leaf);
        }
        return t;
    }

    // ---------- 建议算法（规则 → 名称/尾号/关键词匹配） ----------

    private String suggestAccount(Target t, String payMethod, Map<String, String> accountRules) {
        if (payMethod == null) return null;
        String pm = payMethod.trim();
        if (pm.isEmpty()) return null;
        String ruled = accountRules.get(pm);
        if (ruled != null && t.accountById.containsKey(ruled)) return ruled;
        String tail = ImportSupport.tailFromPayMethod(pm);
        if (tail != null) {
            for (Map<String, Object> a : t.accounts) {
                if (tail.equals(Rows.str(a, "tailNo"))) return Rows.str(a, "id");
            }
        }
        String npm = ImportSupport.norm(pm);
        for (Map<String, Object> a : t.accounts) {
            if (npm.equals(ImportSupport.norm(Rows.str(a, "name")))) return Rows.str(a, "id");
        }
        String base = ImportSupport.norm(pm.replaceAll("[(（].*[)）]", ""));
        if (base.length() >= 2) {
            for (Map<String, Object> a : t.accounts) {
                String n = ImportSupport.norm(Rows.str(a, "name"));
                if (n.length() >= 2 && (n.equals(base) || n.contains(base) || base.contains(n))) return Rows.str(a, "id");
            }
        }
        return null;
    }

    private String suggestTransferTarget(Target t, ImportSupport.RawRow r, String fromAccountId) {
        String text = ImportSupport.norm(nullToEmpty(r.type) + "|" + nullToEmpty(r.counterparty) + "|"
                + nullToEmpty(r.goods) + "|" + nullToEmpty(r.platformCategory) + "|" + nullToEmpty(r.remark));
        if (text.replace("|", "").isEmpty()) return null;
        String best = null;
        int bestLen = 0;
        for (Map<String, Object> a : t.accounts) {
            String id = Rows.str(a, "id");
            if (id.equals(fromAccountId)) continue;
            String n = ImportSupport.norm(Rows.str(a, "name"));
            if (n.length() >= 2 && text.contains(n) && n.length() > bestLen) {
                best = id;
                bestLen = n.length();
            }
        }
        return best;
    }

    private String suggestCategory(Target t, String direction, ImportSupport.RawRow r, String source,
                                   List<Map<String, Object>> categoryRules) {
        String text = nullToEmpty(r.goods) + "|" + nullToEmpty(r.counterparty) + "|" + nullToEmpty(r.platformCategory)
                + "|" + nullToEmpty(r.type) + "|" + nullToEmpty(r.remark);
        for (Map<String, Object> rule : categoryRules) {
            String mk = Rows.str(rule, "match_key");
            String target = Rows.str(rule, "target_id");
            if (mk == null || mk.isEmpty() || target == null) continue;
            if (!text.contains(mk)) continue;
            Map<String, Object> leaf = t.leafById.get(target);
            if (leaf != null && direction.equals(Rows.str(leaf, "direction"))) return target;
        }
        String pcSource = blankToNull(r.platformCategory);
        if (pcSource == null && ImportSupport.ALIPAY.equals(source)) pcSource = blankToNull(r.type);
        if (pcSource != null) {
            String pc = ImportSupport.norm(pcSource);
            if (!pc.isEmpty()) {
                for (Map<String, Object> leaf : t.leaves.getOrDefault(direction, List.of())) {
                    String n = ImportSupport.norm(Rows.str(leaf, "name"));
                    if (n.length() >= 2 && n.equals(pc)) return Rows.str(leaf, "id");
                }
                String best = null;
                int bestLen = 0;
                for (Map<String, Object> leaf : t.leaves.getOrDefault(direction, List.of())) {
                    String n = ImportSupport.norm(Rows.str(leaf, "name"));
                    if (n.length() >= 2 && pc.contains(n) && n.length() > bestLen) {
                        best = Rows.str(leaf, "id");
                        bestLen = n.length();
                    }
                }
                if (best != null) return best;
            }
        }
        String goods = blankToNull(r.goods);
        if (goods != null) {
            String g = ImportSupport.norm(goods);
            String best = null;
            int bestLen = 0;
            for (Map<String, Object> leaf : t.leaves.getOrDefault(direction, List.of())) {
                String n = ImportSupport.norm(Rows.str(leaf, "name"));
                if (n.length() >= 2 && g.contains(n) && n.length() > bestLen) {
                    best = Rows.str(leaf, "id");
                    bestLen = n.length();
                }
            }
            if (best != null) return best;
        }
        return null;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
