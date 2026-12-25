package io.github.lemnum.finance.application.usecase;

import io.github.lemnum.finance.application.domain.ApiException;
import io.github.lemnum.finance.application.domain.Body;
import io.github.lemnum.finance.application.domain.Core;
import io.github.lemnum.finance.application.domain.JsonUtil;
import io.github.lemnum.finance.application.domain.RecordDraft;
import io.github.lemnum.finance.application.domain.Rows;
import io.github.lemnum.finance.application.port.SqlGateway;
import io.github.lemnum.finance.common.domain.Limits;
import io.github.lemnum.finance.common.domain.LoanRules;
import io.github.lemnum.finance.common.domain.RecordTypes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 记一笔 / 退款 / 修改（冲红+更正）/ 删除（仅冲红）/ 明细查询。 */
@Service
public class RecordService {
    private final SqlGateway db;
    private final AccessService access;
    private final RecordSupport support;
    private final LookupSupport lookup;

    public RecordService(SqlGateway db, AccessService access, RecordSupport support, LookupSupport lookup) {
        this.db = db;
        this.access = access;
        this.support = support;
        this.lookup = lookup;
    }

    private static boolean key(Map<String, Object> m, String k) {
        return m.containsKey(k);
    }

    @Transactional
    public Map<String, Object> create(String userId, String ledgerId, Map<String, Object> rawBody) {
        AccessService.LedgerCtx ctx = access.requireLedger(userId, ledgerId, true, "record.write");
        Body b = Body.of(rawBody);
        String type = b.optStr("businessType");
        if (type == null) throw ApiException.of(1001, "businessType 不能为空");
        if ("refund".equals(type)) return createRefund(ctx, userId, b);

        rejectClientOnlyFields(b, type);
        Map<String, Object> values = mergeValues(ledgerId, b, null, false);
        RecordDraft d = buildValidatedDraft(ctx, userId, type, values, null, true);
        d.recordRole = "normal";
        Map<String, Object> row = support.append(ledgerId, d);

        // 还款使剩余本金归零 → 结清
        if ("expense".equals(type) && d.liabilityId != null) {
            settleLiabilityIfZero(ledgerId, d.liabilityId, userId);
        }
        return support.recordView(row);
    }

    private void rejectClientOnlyFields(Body b, String type) {
        if (b.has("specialFlag") && b.get("specialFlag") != null) throw ApiException.of(1005, "specialFlag 不可由客户端传入");
        if (b.has("assetId") && b.get("assetId") != null) throw ApiException.of(1005, "资产关联请走资产接口");
        if (b.has("units") && b.get("units") != null) throw ApiException.of(1005, "units 不可由本接口传入");
        if ("transfer".equals(type)) {
            String tk = b.optStr("transferKind");
            if (tk == null) throw ApiException.of(1005, "transferKind 不能为空");
            if (!RecordTypes.isClientTransferKind(tk)) {
                throw ApiException.of(1005, "该调拨类型由资产接口生成");
            }
        } else if (b.has("transferKind") && b.get("transferKind") != null) {
            throw ApiException.of(1005, "transferKind 仅 transfer 可用");
        }
        if ("opening".equals(type)) {
            String ok = b.optStr("openingKind");
            if (ok == null) throw ApiException.of(1005, "openingKind 不能为空");
            if (!"account".equals(ok)) throw ApiException.of(1005, "负债期初请走负债登记接口");
        } else if (b.has("openingKind") && b.get("openingKind") != null) {
            throw ApiException.of(1005, "openingKind 仅 opening 可用");
        }
        if (type != null && !"refund".equals(type) && b.has("refundOf") && b.get("refundOf") != null) {
            throw ApiException.of(1005, "refundOf 仅 refund 可用");
        }
    }

    /** 把请求字段覆盖到当前值（current 为空=新建）。 */
    private Map<String, Object> mergeValues(String ledgerId, Body b, Map<String, Object> current, boolean refundMode) {
        Map<String, Object> v = new LinkedHashMap<>();
        if (current != null) {
            v.put("businessType", Rows.str(current, "business_type"));
            v.put("amount", Rows.lng(current, "amount"));
            v.put("businessDate", Rows.str(current, "business_date"));
            v.put("categoryId", Rows.str(current, "category_id"));
            v.put("ownerUserId", Rows.str(current, "owner_user_id"));
            List<String> curTags = new ArrayList<>();
            for (Map<String, Object> t : JsonUtil.mapList(Rows.str(current, "tag_snapshots_json"))) {
                curTags.add(String.valueOf(t.get("id")));
            }
            v.put("tagIds", curTags);
            v.put("fromAccountId", Rows.str(current, "from_account_id"));
            v.put("toAccountId", Rows.str(current, "to_account_id"));
            v.put("assetId", Rows.str(current, "asset_id"));
            v.put("liabilityId", Rows.str(current, "liability_id"));
            v.put("transferKind", Rows.str(current, "transfer_kind"));
            v.put("openingKind", Rows.str(current, "opening_kind"));
            v.put("units", Rows.lng(current, "units"));
            v.put("principalAmount", Rows.lng(current, "principal_amount"));
            v.put("interestAmount", Rows.lng(current, "interest_amount"));
            v.put("remark", Rows.str(current, "remark_snapshot"));
            v.put("refundOf", Rows.str(current, "refund_of"));
            v.put("specialFlag", Rows.str(current, "special_flag"));
        }
        for (String k : List.of("businessType", "amount", "businessDate", "categoryId", "ownerUserId",
                "fromAccountId", "toAccountId", "assetId", "liabilityId", "transferKind", "openingKind",
                "units", "principalAmount", "interestAmount", "remark", "refundOf")) {
            if (b.has(k)) v.put(k, b.get(k));
        }
        if (b.has("tagIds")) v.put("tagIds", b.optStringList("tagIds"));
        return v;
    }

    private RecordDraft buildValidatedDraft(AccessService.LedgerCtx ctx, String userId, String type,
                                           Map<String, Object> v, Map<String, Object> current, boolean isNew) {
        String ledgerId = ctx.ledgerId();
        Map<String, Object> ledger = ctx.ledger();
        long now = Core.now();

        // 金额
        Object amtObj = v.get("amount");
        if (amtObj == null) throw ApiException.of(1001, "amount 不能为空");
        if (!(amtObj instanceof Number n) || n.longValue() <= 0) throw ApiException.of(1002, "金额须为正整数");
        long amount = n.longValue();

        // 日期
        String date = v.get("businessDate") == null ? null : String.valueOf(v.get("businessDate"));
        if (date == null) throw ApiException.of(1003, "业务日期不能为空");
        Core.requireBusinessDate(date, Rows.lng(ledger, "created_at", 0), 1003);

        // 备注
        String remark = v.get("remark") == null ? null : String.valueOf(v.get("remark"));
        Core.checkLen(remark, Limits.REMARK, "备注");

        // 标签
        @SuppressWarnings("unchecked")
        List<String> tagIds = v.get("tagIds") == null ? new ArrayList<>() : new ArrayList<>((List<String>) v.get("tagIds"));
        lookup.validateTags(ledgerId, tagIds);

        // 归属人
        String ownerId = v.get("ownerUserId") == null ? null : String.valueOf(v.get("ownerUserId"));
        String ownerName = null;
        if (ownerId != null) {
            Map<String, Object> owner = lookup.memberUser(ledgerId, ownerId);
            ownerName = access.displayName(owner);
        }

        RecordDraft d = new RecordDraft();
        d.id = Core.ulid();
        d.ledgerId = ledgerId;
        d.businessType = type;
        d.logicalRecordId = Core.ulid();
        d.operationId = Core.ulid();
        d.actorUserId = userId;
        d.actorNameSnapshot = access.displayName(access.user(userId));
        d.ownerUserId = ownerId;
        d.ownerNameSnapshot = ownerName;
        d.tagSnapshotsJson = support.tagsJson(tagIds);
        d.amount = amount;
        d.businessDate = date;
        d.createdAt = now;
        d.remarkSnapshot = remark == null || remark.isBlank() ? (("opening".equals(type)) ? "期初建账" : remark) : remark;
        d.specialFlag = v.get("specialFlag") == null ? null : String.valueOf(v.get("specialFlag"));

        String fromId = v.get("fromAccountId") == null ? null : String.valueOf(v.get("fromAccountId"));
        String toId = v.get("toAccountId") == null ? null : String.valueOf(v.get("toAccountId"));
        String categoryId = v.get("categoryId") == null ? null : String.valueOf(v.get("categoryId"));
        String liabilityId = v.get("liabilityId") == null ? null : String.valueOf(v.get("liabilityId"));

        switch (type) {
            case "income" -> {
                if (fromId != null) throw ApiException.of(1007, "收入不能填转出账户");
                if (liabilityId != null) throw ApiException.of(1005, "收入不能关联负债");
                if (v.get("principalAmount") != null || v.get("interestAmount") != null) throw ApiException.of(1005, "收入不能填本息");
                if (categoryId == null) throw ApiException.of(1020, "收入类别不能为空");
                fillCategory(d, ledgerId, categoryId, "income");
                fillAccount(d, ledgerId, "to", toId);
            }
            case "expense" -> {
                if (toId != null) throw ApiException.of(1007, "支出不能填转入账户");
                if (categoryId == null) throw ApiException.of(1020, "支出类别不能为空");
                fillCategory(d, ledgerId, categoryId, "expense");
                fillAccount(d, ledgerId, "from", fromId);
                applyLoanFields(d, v, liabilityId, amount, ledgerId, current);
            }
            case "transfer" -> {
                if (categoryId != null) throw ApiException.of(1005, "调拨不能填类别");
                if (v.get("principalAmount") != null || v.get("interestAmount") != null) throw ApiException.of(1005, "调拨不能填本息");
                String tk = v.get("transferKind") == null ? null : String.valueOf(v.get("transferKind"));
                if (!RecordTypes.isClientTransferKind(tk)) {
                    throw ApiException.of(1005, "不支持该调拨类型");
                }
                d.transferKind = tk;
                if ("account_account".equals(tk)) {
                    if (fromId == null || toId == null) throw ApiException.of(1007, "调拨须同时填写转出与转入账户");
                    if (fromId.equals(toId)) throw ApiException.of(1007, "转出与转入账户不能相同");
                    if (liabilityId != null) throw ApiException.of(1005, "账户调拨不能关联负债");
                    fillAccount(d, ledgerId, "from", fromId);
                    fillAccount(d, ledgerId, "to", toId);
                } else {
                    if (toId == null || fromId != null) throw ApiException.of(1007, "外部转入须填写转入账户且不得填转出账户");
                    fillAccount(d, ledgerId, "to", toId);
                    if (liabilityId != null) {
                        Map<String, Object> l = lookup.activeLiability(ledgerId, liabilityId);
                        d.liabilityId = liabilityId;
                        d.liabilityNameSnapshot = Rows.str(l, "name");
                    }
                }
            }
            case "opening" -> {
                if (categoryId != null) throw ApiException.of(1005, "期初不能填类别");
                if (v.get("principalAmount") != null || v.get("interestAmount") != null) throw ApiException.of(1005, "期初不能填本息");
                String ok = v.get("openingKind") == null ? null : String.valueOf(v.get("openingKind"));
                if (!"account".equals(ok)) throw ApiException.of(1005, "仅支持账户期初");
                if (liabilityId != null) throw ApiException.of(1005, "账户期初不能关联负债");
                if ((fromId == null) == (toId == null)) throw ApiException.of(1008, "期初须恰有转出或转入账户之一");
                String accId = fromId != null ? fromId : toId;
                fillAccount(d, ledgerId, fromId != null ? "from" : "to", accId);
                if (isNew && hasEffectiveOpening(ledgerId, accId, null)) {
                    throw ApiException.of(5007, "该账户已有有效期初流水");
                }
                d.openingKind = "account";
            }
            case "adjustment" -> {
                if (categoryId != null) throw ApiException.of(1005, "余额调整不能填类别");
                if (v.get("principalAmount") != null || v.get("interestAmount") != null) throw ApiException.of(1005, "余额调整不能填本息");
                if (liabilityId != null) throw ApiException.of(1005, "余额调整不能关联负债");
                if ((fromId == null) == (toId == null)) throw ApiException.of(1008, "余额调整须恰有转出或转入账户之一");
                if (d.remarkSnapshot == null || d.remarkSnapshot.isBlank()) throw ApiException.of(1008, "余额调整须填写原因");
                fillAccount(d, ledgerId, fromId != null ? "from" : "to", fromId != null ? fromId : toId);
            }
            default -> throw ApiException.of(1005, "业务类型非法");
        }
        return d;
    }

    private void applyLoanFields(RecordDraft d, Map<String, Object> v, String liabilityId, long amount,
                                 String ledgerId, Map<String, Object> current) {
        Long pa = toLong(v.get("principalAmount"));
        Long ia = toLong(v.get("interestAmount"));
        if (liabilityId == null) {
            if (pa != null || ia != null) throw ApiException.of(1005, "未关联负债不能填本息");
            return;
        }
        Map<String, Object> l = lookup.activeLiability(ledgerId, liabilityId);
        d.liabilityId = liabilityId;
        d.liabilityNameSnapshot = Rows.str(l, "name");
        if (pa == null && ia == null) return; // 不记负债
        LoanRules.Split split = LoanRules.split(amount, pa, ia);
        if (split == null) throw ApiException.of(1009, "本息之和须等于金额");
        pa = split.getPrincipal();
        ia = split.getInterest();
        long remaining = support.liabilityRemainingPrincipal(ledgerId, liabilityId);
        if (pa > remaining) throw ApiException.of(1009, "归还本金不能超过剩余本金");
        d.principalAmount = pa;
        d.interestAmount = ia;
    }

    private static Long toLong(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.longValue();
        throw ApiException.of(1001, "数值格式错误");
    }

    private void fillCategory(RecordDraft d, String ledgerId, String categoryId, String direction) {
        Map<String, Object> c = lookup.category(ledgerId, categoryId, true);
        if (!direction.equals(Rows.str(c, "direction"))) throw ApiException.of(1012, "类别方向与业务类型不符");
        d.categoryId = categoryId;
        d.categoryNameSnapshot = Rows.str(c, "name");
        d.categoryPathSnapshot = lookup.categoryPath(ledgerId, categoryId);
    }

    private void fillAccount(RecordDraft d, String ledgerId, String side, String accountId) {
        if (accountId == null) return;
        Map<String, Object> a = lookup.activeAccount(ledgerId, accountId);
        if ("from".equals(side)) {
            d.fromAccountId = accountId;
            d.fromAccountNameSnapshot = Rows.str(a, "name");
            d.fromAccountTailSnapshot = Rows.str(a, "tail_no");
        } else {
            d.toAccountId = accountId;
            d.toAccountNameSnapshot = Rows.str(a, "name");
            d.toAccountTailSnapshot = Rows.str(a, "tail_no");
        }
    }

    private boolean hasEffectiveOpening(String ledgerId, String accountId, String excludeLogicalId) {
        for (Map<String, Object> r : support.effectiveRows(ledgerId)) {
            if (!"opening".equals(Rows.str(r, "business_type"))) continue;
            if (!"account".equals(Rows.str(r, "opening_kind"))) continue;
            String from = Rows.str(r, "from_account_id");
            String to = Rows.str(r, "to_account_id");
            if (accountId.equals(from) || accountId.equals(to)) {
                if (excludeLogicalId != null && excludeLogicalId.equals(Rows.str(r, "logical_record_id"))) continue;
                return true;
            }
        }
        return false;
    }

    // ---------------- 退款 ----------------

    private Map<String, Object> createRefund(AccessService.LedgerCtx ctx, String userId, Body b) {
        Map<String, Object> v = new LinkedHashMap<>();
        if (b.has("fromAccountId")) v.put("fromAccountId", b.get("fromAccountId"));
        if (b.has("categoryId")) v.put("categoryId", b.optStr("categoryId"));
        if (b.has("amount")) v.put("amount", b.get("amount"));
        if (b.has("businessDate")) v.put("businessDate", b.optStr("businessDate"));
        if (b.has("remark")) v.put("remark", b.optStr("remark"));
        if (b.has("ownerUserId")) v.put("ownerUserId", b.optStr("ownerUserId"));
        if (b.has("tagIds")) v.put("tagIds", b.optStringList("tagIds"));
        if (b.has("toAccountId")) v.put("toAccountId", b.optStr("toAccountId"));
        if (b.has("assetId")) v.put("assetId", b.optStr("assetId"));
        if (b.has("liabilityId")) v.put("liabilityId", b.optStr("liabilityId"));
        RecordDraft d = buildRefundDraft(ctx, userId, b.optStr("refundOf"), v, Core.ulid());
        return support.recordView(support.append(ctx.ledgerId(), d));
    }

    /**
     * 退款草稿（POST /records 退款 与 账单导入共用）；v 里缺省（或为 null）的字段继承原单。
     * 校验口径与 createRefund 逐条一致。
     */
    private RecordDraft buildRefundDraft(AccessService.LedgerCtx ctx, String userId, String refundOfLogical,
                                         Map<String, Object> v, String operationId) {
        String ledgerId = ctx.ledgerId();
        Map<String, Object> orig = resolveRefundOriginal(ledgerId, refundOfLogical);
        if (v.get("fromAccountId") != null) throw ApiException.of(1007, "退款不能填转出账户");
        String reqCategory = v.get("categoryId") == null ? null : String.valueOf(v.get("categoryId"));
        if (reqCategory != null && !reqCategory.isEmpty() && !reqCategory.equals(Rows.str(orig, "category_id"))) {
            throw ApiException.of(1010, "退款类别须继承原支出，不可修改");
        }
        long amount = requirePositiveAmount(v.get("amount"));
        String date = v.get("businessDate") == null ? null : String.valueOf(v.get("businessDate"));
        if (date == null) throw ApiException.of(1003, "业务日期不能为空");
        Core.requireBusinessDate(date, Rows.lng(ctx.ledger(), "created_at", 0), 1003);
        String remark = v.get("remark") == null ? null : String.valueOf(v.get("remark"));
        Core.checkLen(remark, Limits.REMARK, "备注");

        long existing = support.refundedAmount(ledgerId, refundOfLogical);
        long origAmount = Rows.lng(orig, "amount", 0);
        if (existing + amount > origAmount) throw ApiException.of(1010, "累计退款不能超过原支出金额");

        String ownerId = v.get("ownerUserId") == null ? Rows.str(orig, "owner_user_id") : String.valueOf(v.get("ownerUserId"));
        String ownerName = null;
        if (ownerId != null) ownerName = access.displayName(lookup.memberUser(ledgerId, ownerId));

        List<String> tagIds = null;
        if (v.get("tagIds") instanceof List<?> l) {
            tagIds = new ArrayList<>();
            for (Object o : l) if (o != null) tagIds.add(String.valueOf(o));
        }
        if (tagIds == null) {
            tagIds = new ArrayList<>();
            for (Map<String, Object> t : JsonUtil.mapList(Rows.str(orig, "tag_snapshots_json"))) tagIds.add(String.valueOf(t.get("id")));
        }
        lookup.validateTags(ledgerId, tagIds);

        String toAccountId = v.get("toAccountId") == null ? Rows.str(orig, "from_account_id") : String.valueOf(v.get("toAccountId"));
        Map<String, Object> toAcc = toAccountId == null ? null : lookup.activeAccount(ledgerId, toAccountId);
        String liabilityId = v.get("liabilityId") == null ? Rows.str(orig, "liability_id") : String.valueOf(v.get("liabilityId"));
        Map<String, Object> liability = liabilityId == null ? null : lookup.activeLiability(ledgerId, liabilityId);
        String assetId = v.get("assetId") == null ? Rows.str(orig, "asset_id") : String.valueOf(v.get("assetId"));
        Map<String, Object> asset = assetId == null ? null : lookup.activeAsset(ledgerId, assetId);

        RecordDraft d = new RecordDraft();
        d.id = Core.ulid();
        d.ledgerId = ledgerId;
        d.businessType = "refund";
        d.recordRole = "normal";
        d.logicalRecordId = Core.ulid();
        d.operationId = operationId;
        d.refundOf = Rows.str(orig, "logical_record_id");
        d.actorUserId = userId;
        d.actorNameSnapshot = access.displayName(access.user(userId));
        d.ownerUserId = ownerId;
        d.ownerNameSnapshot = ownerName;
        d.categoryId = Rows.str(orig, "category_id");
        d.categoryNameSnapshot = Rows.str(orig, "category_name_snapshot");
        d.categoryPathSnapshot = Rows.str(orig, "category_path_snapshot");
        d.tagSnapshotsJson = support.tagsJson(tagIds);
        if (toAcc != null) {
            d.toAccountId = toAccountId;
            d.toAccountNameSnapshot = Rows.str(toAcc, "name");
            d.toAccountTailSnapshot = Rows.str(toAcc, "tail_no");
        }
        if (asset != null) {
            d.assetId = assetId;
            d.assetNameSnapshot = Rows.str(asset, "name");
        }
        if (liability != null) {
            d.liabilityId = liabilityId;
            d.liabilityNameSnapshot = Rows.str(liability, "name");
        }
        d.amount = amount;
        d.businessDate = date;
        d.createdAt = Core.now();
        d.remarkSnapshot = remark;
        return d;
    }

    /** 导入用：按归一后的值构建 normal 草稿（校验口径同 POST /records，不写库）。 */
    RecordDraft buildImportDraft(AccessService.LedgerCtx ctx, String userId, String type,
                                 Map<String, Object> values, String operationId) {
        RecordDraft d = buildValidatedDraft(ctx, userId, type, values, null, true);
        d.recordRole = "normal";
        d.operationId = operationId;
        return d;
    }

    /** 导入用：按归一后的值构建退款草稿（不写库；原单须为本账本有效支出）。 */
    RecordDraft buildImportRefundDraft(AccessService.LedgerCtx ctx, String userId, String refundOfLogicalId,
                                       Map<String, Object> values, String operationId) {
        return buildRefundDraft(ctx, userId, refundOfLogicalId, values, operationId);
    }

    private Map<String, Object> resolveRefundOriginal(String ledgerId, String refundOf) {
        if (refundOf == null) throw ApiException.of(1010, "退款须关联原支出");
        Map<String, Object> orig = support.effectiveRecord(ledgerId, refundOf);
        if (orig == null || !"expense".equals(Rows.str(orig, "business_type"))) {
            throw ApiException.of(1010, "退款关联的原支出不存在或已被删除");
        }
        return orig;
    }

    private static long requirePositiveAmount(Object o) {
        if (o == null) throw ApiException.of(1001, "amount 不能为空");
        if (!(o instanceof Number n) || n.longValue() <= 0) throw ApiException.of(1002, "金额须为正整数");
        return n.longValue();
    }

    // ---------------- 修改 / 删除 ----------------

    @Transactional
    public Map<String, Object> modify(String userId, String ledgerId, String logicalId, Map<String, Object> rawBody) {
        access.requireLedger(userId, ledgerId, true, "record.write");
        Body b = Body.of(rawBody);
        Map<String, Object> current = support.effectiveRecord(ledgerId, logicalId);
        if (current == null) throw ApiException.of(4002, "流水不存在或已删除");
        String curType = Rows.str(current, "business_type");

        if (b.has("businessType") && b.get("businessType") != null && !curType.equals(b.get("businessType"))) {
            throw ApiException.of(1019, "业务类型不可修改，类型记错请删除后重记");
        }
        if (b.has("refundOf") && b.get("refundOf") != null && !String.valueOf(b.get("refundOf")).equals(Rows.str(current, "refund_of"))) {
            throw ApiException.of(1019, "退款关联原单不可修改");
        }
        if (b.has("assetId") && b.get("assetId") != null && !String.valueOf(b.get("assetId")).equals(Rows.str(current, "asset_id"))) {
            throw ApiException.of(1019, "资产关联不可修改");
        }
        if (b.has("transferKind") && b.get("transferKind") != null && !String.valueOf(b.get("transferKind")).equals(Rows.str(current, "transfer_kind"))) {
            throw ApiException.of(1019, "调拨类型不可修改");
        }
        if (b.has("openingKind") && b.get("openingKind") != null && !String.valueOf(b.get("openingKind")).equals(Rows.str(current, "opening_kind"))) {
            throw ApiException.of(1019, "期初类型不可修改");
        }

        Map<String, Object> values = mergeValues(ledgerId, b, current, false);
        String curDate = Rows.str(current, "business_date");
        Object reqDateObj = b.has("businessDate") ? b.get("businessDate") : null;
        boolean periodShifted = false;
        if (reqDateObj == null || String.valueOf(reqDateObj).equals(curDate)) {
            values.put("businessDate", curDate);
        } else {
            values.put("businessDate", String.valueOf(reqDateObj));
            periodShifted = true;
        }

        RecordDraft correction;
        if ("refund".equals(curType)) {
            correction = buildRefundCorrection(ledgerId, userId, logicalId, current, values);
        } else {
            if ("expense".equals(curType)) {
                long refunded = support.refundedAmount(ledgerId, logicalId);
                long newAmount = requirePositiveAmount(values.get("amount"));
                if (refunded > 0 && newAmount < refunded) {
                    throw ApiException.of(1010, "原单存在有效退款，金额不能低于累计退款");
                }
            }
            AccessService.LedgerCtx ctx = access.requireLedger(userId, ledgerId, true, "record.write");
            correction = buildValidatedDraft(ctx, userId, curType, values, current, false);
            correction.logicalRecordId = logicalId;
            correction.operationId = Core.ulid();
            correction.recordRole = "correction";
            if ("opening".equals(curType) && correction.openingKind != null) {
                String accId = correction.fromAccountId != null ? correction.fromAccountId : correction.toAccountId;
                if (!isSameAccountOpening(ledgerId, logicalId, accId) && hasEffectiveOpening(ledgerId, accId, logicalId)) {
                    throw ApiException.of(5007, "该账户已有有效期初流水");
                }
            }
        }

        String opId = correction.operationId;
        RecordDraft reversal = reversalOf(current, opId, Core.now());
        Map<String, Object> revRow = support.append(ledgerId, reversal);
        Map<String, Object> corRow = support.append(ledgerId, correction);

        if ("expense".equals(curType) && correction.liabilityId != null) {
            settleLiabilityIfZero(ledgerId, correction.liabilityId, userId);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("reversal", support.recordView(revRow));
        out.put("correction", support.recordView(corRow));
        out.put("periodShifted", periodShifted);
        return out;
    }

    private boolean isSameAccountOpening(String ledgerId, String logicalId, String accountId) {
        Map<String, Object> cur = support.effectiveRecord(ledgerId, logicalId);
        if (cur == null) return false;
        String from = Rows.str(cur, "from_account_id");
        String to = Rows.str(cur, "to_account_id");
        return accountId.equals(from) || accountId.equals(to);
    }

    private RecordDraft buildRefundCorrection(String ledgerId, String userId, String logicalId,
                                              Map<String, Object> current, Map<String, Object> v) {
        Map<String, Object> orig = resolveRefundOriginal(ledgerId, Rows.str(current, "refund_of"));
        String origLogical = Rows.str(orig, "logical_record_id");
        long amount = requirePositiveAmount(v.get("amount"));
        if (v.get("fromAccountId") != null) throw ApiException.of(1007, "退款不能填转出账户");
        String cat = v.get("categoryId") == null ? null : String.valueOf(v.get("categoryId"));
        if (cat != null && !cat.equals(Rows.str(orig, "category_id"))) {
            throw ApiException.of(1010, "退款类别须继承原支出，不可修改");
        }
        long others = support.refundedAmount(ledgerId, origLogical) - Rows.lng(current, "amount", 0);
        if (others + amount > Rows.lng(orig, "amount", 0)) throw ApiException.of(1010, "累计退款不能超过原支出金额");

        String date = String.valueOf(v.get("businessDate"));
        Core.requireBusinessDate(date, Rows.lng(db.queryOne("SELECT created_at FROM ledger WHERE id=?", ledgerId), "created_at", 0), 1003);
        String remark = v.get("remark") == null ? null : String.valueOf(v.get("remark"));
        Core.checkLen(remark, Limits.REMARK, "备注");

        String ownerId = v.get("ownerUserId") == null ? Rows.str(orig, "owner_user_id") : String.valueOf(v.get("ownerUserId"));
        String ownerName = ownerId == null ? null : access.displayName(lookup.memberUser(ledgerId, ownerId));
        @SuppressWarnings("unchecked")
        List<String> tagIds = v.get("tagIds") == null ? new ArrayList<>() : new ArrayList<>((List<String>) v.get("tagIds"));
        lookup.validateTags(ledgerId, tagIds);

        String toId = v.get("toAccountId") == null ? Rows.str(orig, "from_account_id") : String.valueOf(v.get("toAccountId"));
        Map<String, Object> toAcc = toId == null ? null : lookup.activeAccount(ledgerId, toId);
        String liabilityId = v.get("liabilityId") == null ? Rows.str(orig, "liability_id") : String.valueOf(v.get("liabilityId"));
        Map<String, Object> liability = liabilityId == null ? null : lookup.activeLiability(ledgerId, liabilityId);
        String assetId = v.get("assetId") == null ? Rows.str(orig, "asset_id") : String.valueOf(v.get("assetId"));
        Map<String, Object> asset = assetId == null ? null : lookup.activeAsset(ledgerId, assetId);

        RecordDraft d = new RecordDraft();
        d.id = Core.ulid();
        d.ledgerId = ledgerId;
        d.businessType = "refund";
        d.recordRole = "correction";
        d.logicalRecordId = logicalId;
        d.operationId = Core.ulid();
        d.refundOf = origLogical;
        d.actorUserId = userId;
        d.actorNameSnapshot = access.displayName(access.user(userId));
        d.ownerUserId = ownerId;
        d.ownerNameSnapshot = ownerName;
        d.categoryId = Rows.str(orig, "category_id");
        d.categoryNameSnapshot = Rows.str(orig, "category_name_snapshot");
        d.categoryPathSnapshot = Rows.str(orig, "category_path_snapshot");
        d.tagSnapshotsJson = support.tagsJson(tagIds);
        if (toAcc != null) {
            d.toAccountId = toId;
            d.toAccountNameSnapshot = Rows.str(toAcc, "name");
            d.toAccountTailSnapshot = Rows.str(toAcc, "tail_no");
        }
        if (asset != null) {
            d.assetId = assetId;
            d.assetNameSnapshot = Rows.str(asset, "name");
        }
        if (liability != null) {
            d.liabilityId = liabilityId;
            d.liabilityNameSnapshot = Rows.str(liability, "name");
        }
        d.amount = amount;
        d.businessDate = date;
        d.createdAt = Core.now();
        d.remarkSnapshot = remark;
        return d;
    }

    private RecordDraft reversalOf(Map<String, Object> current, String operationId, long now) {
        RecordDraft r = RecordDraft.fromRow(current);
        r.id = Core.ulid();
        r.operationId = operationId;
        r.recordRole = "reversal";
        r.reversalOf = Rows.str(current, "id");
        r.createdAt = now;
        r.amount = -r.amount;
        if (r.units != null) r.units = -r.units;
        if (r.principalAmount != null) r.principalAmount = -r.principalAmount;
        if (r.interestAmount != null) r.interestAmount = -r.interestAmount;
        return r;
    }

    @Transactional
    public Map<String, Object> delete(String userId, String ledgerId, String logicalId) {
        access.requireLedger(userId, ledgerId, true, "record.write");
        Map<String, Object> current = support.effectiveRecord(ledgerId, logicalId);
        if (current == null) throw ApiException.of(4002, "流水不存在或已删除");
        if ("expense".equals(Rows.str(current, "business_type"))) {
            if (support.refundedAmount(ledgerId, logicalId) > 0) {
                throw ApiException.of(1010, "原支出存在有效退款，请先冲红相关退款");
            }
        }
        String opId = Core.ulid();
        RecordDraft reversal = reversalOf(current, opId, Core.now());
        Map<String, Object> row = support.append(ledgerId, reversal);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("reversal", support.recordView(row));
        return out;
    }

    private void settleLiabilityIfZero(String ledgerId, String liabilityId, String userId) {
        Map<String, Object> l = db.queryOne("SELECT * FROM liability WHERE id=? AND ledger_id=?", liabilityId, ledgerId);
        if (l == null || !"active".equals(Rows.str(l, "status"))) return;
        if (support.liabilityRemainingPrincipal(ledgerId, liabilityId) <= 0) {
            db.update("UPDATE liability SET status='settled', updated_at=? WHERE id=?", Core.now(), liabilityId);
            access.logEvent(ledgerId, userId, "liability.settle", "liability", liabilityId,
                    Map.of("status", "active"), Map.of("status", "settled"));
        }
    }

    // ---------------- 查询 ----------------

    public Map<String, Object> list(String userId, String ledgerId, Map<String, String> params) {
        access.requireMember(userId, ledgerId);
        String scope = params.getOrDefault("scope", "effective");
        if (!"effective".equals(scope) && !"all".equals(scope)) throw ApiException.of(1018, "scope 参数非法");
        int page = parseIntParam(params.get("page"), 1, 1018);
        int size = parseIntParam(params.get("size"), 20, 1018);
        if (page < 1) throw ApiException.of(1018, "page 非法");
        if (size < 1 || size > 100) throw ApiException.of(1018, "size 须在 1..100");

        List<Map<String, Object>> rows = "all".equals(scope)
                ? support.allRows(ledgerId)
                : support.effectiveRows(ledgerId);

        Set<String> types = null;
        String bt = params.get("businessType");
        if (bt != null && !bt.isBlank()) {
            types = new java.util.HashSet<>();
            for (String t : bt.split(",")) {
                String s = t.trim();
                if (!RecordTypes.isValidBusinessType(s)) {
                    throw ApiException.of(1005, "businessType 非法");
                }
                types.add(s);
            }
        }
        String dateFrom = params.get("dateFrom");
        String dateTo = params.get("dateTo");
        if (dateFrom != null && !dateFrom.isBlank()) Core.parseDate(dateFrom, 1003, "dateFrom 格式非法");
        if (dateTo != null && !dateTo.isBlank()) Core.parseDate(dateTo, 1003, "dateTo 格式非法");
        if (dateFrom != null && dateTo != null && dateFrom.compareTo(dateTo) > 0) throw ApiException.of(1018, "dateFrom 不能晚于 dateTo");
        Set<String> catSet = null;
        String categoryId = params.get("categoryId");
        if (categoryId != null && !categoryId.isBlank()) {
            boolean subs = !"false".equalsIgnoreCase(params.getOrDefault("includeSubcategories", "true"));
            catSet = subs ? lookup.categorySubtree(ledgerId, categoryId) : Set.of(categoryId);
        }
        String ownerUserId = params.get("ownerUserId");
        String tagId = params.get("tagId");
        String accountId = params.get("accountId");
        String assetId = params.get("assetId");
        String liabilityId = params.get("liabilityId");
        String planId = params.get("planId");
        String specialFlag = params.get("specialFlag");
        if (specialFlag != null && !specialFlag.isBlank() && !RecordTypes.SPECIAL_INVESTMENT_LOSS.equals(specialFlag)) {
            throw ApiException.of(1005, "specialFlag 非法");
        }
        String keyword = params.get("keyword");
        if (keyword != null) {
            if (keyword.length() > Limits.KEYWORD) throw ApiException.of(1004, "keyword 过长");
            keyword = keyword.toLowerCase();
        }

        List<Map<String, Object>> filtered = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            if (types != null && !types.contains(Rows.str(r, "business_type"))) continue;
            String bd = Rows.str(r, "business_date");
            if (dateFrom != null && !dateFrom.isBlank() && bd.compareTo(dateFrom) < 0) continue;
            if (dateTo != null && !dateTo.isBlank() && bd.compareTo(dateTo) > 0) continue;
            if (catSet != null && !catSet.contains(Rows.str(r, "category_id"))) continue;
            if (ownerUserId != null && !ownerUserId.isBlank()) {
                if ("public".equals(ownerUserId)) {
                    if (Rows.str(r, "owner_user_id") != null) continue;
                } else if (!ownerUserId.equals(Rows.str(r, "owner_user_id"))) continue;
            }
            if (tagId != null && !tagId.isBlank()) {
                boolean hit = false;
                for (Map<String, Object> t : JsonUtil.mapList(Rows.str(r, "tag_snapshots_json"))) {
                    if (tagId.equals(String.valueOf(t.get("id")))) { hit = true; break; }
                }
                if (!hit) continue;
            }
            if (accountId != null && !accountId.isBlank()) {
                if (!accountId.equals(Rows.str(r, "from_account_id")) && !accountId.equals(Rows.str(r, "to_account_id"))) continue;
            }
            if (assetId != null && !assetId.isBlank() && !assetId.equals(Rows.str(r, "asset_id"))) continue;
            if (liabilityId != null && !liabilityId.isBlank() && !liabilityId.equals(Rows.str(r, "liability_id"))) continue;
            if (planId != null && !planId.isBlank() && !planId.equals(Rows.str(r, "plan_id"))) continue;
            if (specialFlag != null && !specialFlag.isBlank() && !specialFlag.equals(Rows.str(r, "special_flag"))) continue;
            if (keyword != null && !keyword.isBlank()) {
                String rem = Rows.str(r, "remark_snapshot");
                if (rem == null || !rem.toLowerCase().contains(keyword)) continue;
            }
            filtered.add(r);
        }
        filtered.sort(Comparator
                .comparing((Map<String, Object> r) -> Rows.str(r, "business_date"), Comparator.reverseOrder())
                .thenComparing(r -> Rows.lng(r, "seq", 0), Comparator.reverseOrder()));
        int total = filtered.size();
        int fromIdx = (page - 1) * size;
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = fromIdx; i < total && i < fromIdx + size; i++) {
            items.add(support.recordView(filtered.get(i)));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", total);
        out.put("page", page);
        out.put("size", size);
        out.put("hasMore", page * size < total);
        return out;
    }

    private static int parseIntParam(String s, int def, int err) {
        if (s == null || s.isBlank()) return def;
        try {
            return Integer.parseInt(s);
        } catch (Exception e) {
            throw ApiException.of(err, "分页参数非法");
        }
    }

    public Map<String, Object> detail(String userId, String ledgerId, String logicalId) {
        access.requireMember(userId, ledgerId);
        List<Map<String, Object>> rows = db.query(
                "SELECT * FROM record WHERE ledger_id=? AND logical_record_id=? ORDER BY seq ASC", ledgerId, logicalId);
        if (rows.isEmpty()) throw ApiException.of(4002, "流水不存在");
        Map<String, Map<String, Object>> eff = support.effectiveByLogical(ledgerId);
        Map<String, Object> effective = eff.get(logicalId);
        List<Map<String, Object>> refunds = support.effectiveRefunds(ledgerId, logicalId);
        long refunded = 0;
        for (Map<String, Object> r : refunds) refunded += Rows.lng(r, "amount", 0);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("logicalRecordId", logicalId);
        out.put("effective", support.recordView(effective));
        out.put("refundedAmount", refunded);
        Long refundable = null;
        if (effective != null && "expense".equals(Rows.str(effective, "business_type"))) {
            refundable = Math.max(0, Rows.lng(effective, "amount", 0) - refunded);
        }
        out.put("refundableAmount", refundable);
        List<Map<String, Object>> refundViews = new ArrayList<>();
        for (Map<String, Object> r : refunds) refundViews.add(support.recordView(r));
        out.put("refunds", refundViews);

        Map<String, List<Map<String, Object>>> groups = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            groups.computeIfAbsent(Rows.str(r, "operation_id"), k -> new ArrayList<>()).add(r);
        }
        List<Map<String, Object>> history = new ArrayList<>();
        List<List<Map<String, Object>>> groupList = new ArrayList<>(groups.values());
        groupList.sort(Comparator.comparingInt((List<Map<String, Object>> g) -> Rows.integer(g.get(g.size() - 1), "seq", 0)).reversed());
        for (List<Map<String, Object>> g : groupList) {
            Map<String, Object> rev = null, cor = null;
            for (Map<String, Object> r : g) {
                String role = Rows.str(r, "record_role");
                if ("reversal".equals(role)) rev = r;
                else if ("correction".equals(role) || "normal".equals(role)) cor = r;
            }
            Map<String, Object> h = new LinkedHashMap<>();
            h.put("operationId", Rows.str(g.get(0), "operation_id"));
            h.put("createdAt", Rows.lng(g.get(0), "created_at"));
            h.put("actorUserId", Rows.str(g.get(0), "actor_user_id"));
            h.put("actorName", Rows.str(g.get(0), "actor_name_snapshot"));
            h.put("reversal", support.recordView(rev));
            h.put("correction", support.recordView(cor));
            boolean shifted = rev != null && cor != null
                    && !Rows.str(rev, "business_date").equals(Rows.str(cor, "business_date"));
            h.put("periodShifted", shifted);
            history.add(h);
        }
        out.put("history", history);
        return out;
    }
}
