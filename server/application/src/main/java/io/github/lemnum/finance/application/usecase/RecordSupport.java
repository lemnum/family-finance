package io.github.lemnum.finance.application.usecase;

import io.github.lemnum.finance.application.domain.ApiException;
import io.github.lemnum.finance.application.domain.Core;
import io.github.lemnum.finance.application.domain.JsonUtil;
import io.github.lemnum.finance.application.domain.RecordDraft;
import io.github.lemnum.finance.application.domain.Rows;
import io.github.lemnum.finance.application.port.SqlGateway;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Service;

/** 流水链追加、有效态解析、快照与视图转换。 */
@Service
public class RecordSupport {
    private final SqlGateway db;

    public RecordSupport(SqlGateway db) {
        this.db = db;
    }

    public static String canonicalContent(RecordDraft d) {
        Object[] vals = d.contentValues();
        StringBuilder sb = new StringBuilder(1024);
        sb.append('{');
        for (int i = 0; i < RecordDraft.COLUMNS.length; i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(RecordDraft.COLUMNS[i]).append("\":");
            Object v = vals[i];
            if (v == null) sb.append("null");
            else if (v instanceof Number || v instanceof Boolean) sb.append(v);
            else sb.append(Core.jsonString(String.valueOf(v)));
        }
        sb.append('}');
        return sb.toString();
    }

    public static String computeHash(int seq, RecordDraft d, String prevHash) {
        return Core.sha256Hex(seq + canonicalContent(d) + prevHash);
    }

    public Map<String, Object> append(String ledgerId, RecordDraft d) {
        Map<String, Object> ledger = db.queryOne("SELECT * FROM ledger WHERE id=?", ledgerId);
        if (ledger == null) throw ApiException.of(4001, "账本不存在或不可访问");
        int seq = Rows.integer(ledger, "chain_head_seq", 0) + 1;
        String prev = Rows.str(ledger, "chain_head_hash");
        if (d.id == null) d.id = Core.ulid();
        if (d.createdAt == 0) d.createdAt = Core.now();
        if (d.ledgerId == null) d.ledgerId = ledgerId;
        if (d.recordRole == null) d.recordRole = "normal";
        if (d.tagSnapshotsJson == null) d.tagSnapshotsJson = "[]";
        String hash = computeHash(seq, d, prev);
        db.update("INSERT INTO record(seq, prev_hash, hash, " + String.join(", ", RecordDraft.COLUMNS) + ") VALUES ("
                        + "?,".repeat(RecordDraft.COLUMNS.length + 2) + "?)",
                prepend(seq, prev, hash, d.contentValues()));
        db.update("UPDATE ledger SET chain_head_seq=?, chain_head_hash=?, updated_at=? WHERE id=?",
                seq, hash, Core.now(), ledgerId);
        Map<String, Object> row = d.toRow();
        row.put("seq", seq);
        row.put("prev_hash", prev);
        row.put("hash", hash);
        return row;
    }

    private static Object[] prepend(int seq, String prev, String hash, Object[] rest) {
        Object[] out = new Object[rest.length + 3];
        out[0] = seq;
        out[1] = prev;
        out[2] = hash;
        System.arraycopy(rest, 0, out, 3, rest.length);
        return out;
    }

    public List<Map<String, Object>> allRows(String ledgerId) {
        return db.query("SELECT * FROM record WHERE ledger_id=? ORDER BY seq ASC", ledgerId);
    }

    /** 有效态：同一逻辑单下未被 reversal 指向的 normal/correction 中 seq 最大者。 */
    public Map<String, Map<String, Object>> effectiveByLogical(String ledgerId) {
        List<Map<String, Object>> rows = allRows(ledgerId);
        Map<String, java.util.Set<String>> reversed = new java.util.HashMap<>();
        for (Map<String, Object> r : rows) {
            if ("reversal".equals(Rows.str(r, "record_role"))) {
                String target = Rows.str(r, "reversal_of");
                if (target != null) reversed.computeIfAbsent(target, k -> new java.util.HashSet<>()).add(Rows.str(r, "logical_record_id"));
            }
        }
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            String role = Rows.str(r, "record_role");
            if (!"normal".equals(role) && !"correction".equals(role)) continue;
            if (reversed.getOrDefault(Rows.str(r, "logical_record_id"), java.util.Set.of()).contains(Rows.str(r, "id"))) continue;
            out.put(Rows.str(r, "logical_record_id"), r);
        }
        return out;
    }

    public Map<String, Object> effectiveRecord(String ledgerId, String logicalId) {
        return effectiveByLogical(ledgerId).get(logicalId);
    }

    public List<Map<String, Object>> effectiveRows(String ledgerId) {
        List<Map<String, Object>> out = new ArrayList<>(effectiveByLogical(ledgerId).values());
        out.sort(Comparator.comparingInt(r -> Rows.integer(r, "seq", 0)));
        return out;
    }

    public List<Map<String, Object>> effectiveRefunds(String ledgerId, String originalLogicalId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : effectiveRows(ledgerId)) {
            if ("refund".equals(Rows.str(r, "business_type")) && originalLogicalId.equals(Rows.str(r, "refund_of"))) {
                out.add(r);
            }
        }
        return out;
    }

    public long refundedAmount(String ledgerId, String originalLogicalId) {
        long sum = 0;
        for (Map<String, Object> r : effectiveRefunds(ledgerId, originalLogicalId)) {
            sum += Rows.lng(r, "amount", 0);
        }
        return sum;
    }

    private static long signedSum(List<Map<String, Object>> rows, String field) {
        long s = 0;
        for (Map<String, Object> r : rows) s += Rows.lng(r, field, 0);
        return s;
    }

    public Map<String, Object> recordView(Map<String, Object> r) {
        if (r == null) return null;
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", Rows.str(r, "id"));
        v.put("ledgerId", Rows.str(r, "ledger_id"));
        v.put("seq", Rows.lng(r, "seq"));
        v.put("businessType", Rows.str(r, "business_type"));
        v.put("recordRole", Rows.str(r, "record_role"));
        v.put("logicalRecordId", Rows.str(r, "logical_record_id"));
        v.put("operationId", Rows.str(r, "operation_id"));
        v.put("reversalOf", Rows.str(r, "reversal_of"));
        v.put("refundOf", Rows.str(r, "refund_of"));
        v.put("amount", Rows.lng(r, "amount"));
        v.put("principalAmount", Rows.lng(r, "principal_amount"));
        v.put("interestAmount", Rows.lng(r, "interest_amount"));
        v.put("businessDate", Rows.str(r, "business_date"));
        v.put("createdAt", Rows.lng(r, "created_at"));
        v.put("actorUserId", Rows.str(r, "actor_user_id"));
        v.put("actorName", Rows.str(r, "actor_name_snapshot"));
        v.put("ownerUserId", Rows.str(r, "owner_user_id"));
        v.put("ownerName", Rows.str(r, "owner_name_snapshot"));
        v.put("categoryId", Rows.str(r, "category_id"));
        v.put("categoryName", Rows.str(r, "category_name_snapshot"));
        v.put("categoryPath", Rows.str(r, "category_path_snapshot"));
        v.put("tags", tagViews(Rows.str(r, "tag_snapshots_json")));
        v.put("fromAccount", accountRef(Rows.str(r, "from_account_id"), Rows.str(r, "from_account_name_snapshot"),
                Rows.str(r, "from_account_tail_snapshot")));
        v.put("toAccount", accountRef(Rows.str(r, "to_account_id"), Rows.str(r, "to_account_name_snapshot"),
                Rows.str(r, "to_account_tail_snapshot")));
        v.put("assetId", Rows.str(r, "asset_id"));
        v.put("assetName", Rows.str(r, "asset_name_snapshot"));
        v.put("units", Rows.lng(r, "units"));
        v.put("liabilityId", Rows.str(r, "liability_id"));
        v.put("liabilityName", Rows.str(r, "liability_name_snapshot"));
        v.put("transferKind", Rows.str(r, "transfer_kind"));
        v.put("openingKind", Rows.str(r, "opening_kind"));
        v.put("remark", Rows.str(r, "remark_snapshot"));
        v.put("specialFlag", Rows.str(r, "special_flag"));
        v.put("planId", Rows.str(r, "plan_id"));
        v.put("planDirection", Rows.str(r, "plan_direction"));
        v.put("occurrenceNo", Rows.lng(r, "occurrence_no"));
        v.put("periodNo", Rows.lng(r, "period_no"));
        return v;
    }

    private static Map<String, Object> accountRef(String id, String name, String tail) {
        if (id == null) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("name", name);
        m.put("tailNo", tail);
        return m;
    }

    public static List<Map<String, Object>> tagViews(String json) {
        return JsonUtil.mapList(json);
    }

    public String tagsJson(List<String> tagIds) {
        if (tagIds == null || tagIds.isEmpty()) return "[]";
        List<Map<String, Object>> snaps = new ArrayList<>();
        for (String id : new java.util.TreeSet<>(tagIds)) {
            Map<String, Object> t = db.queryOne("SELECT id, name FROM tag WHERE id=? AND deleted_seq=0", id);
            if (t == null) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("name", Rows.str(t, "name"));
            snaps.add(m);
        }
        return JsonUtil.stringify(snaps);
    }

    /** 账户余额投影（§5.2）。 */
    public long accountBalance(String ledgerId, String accountId) {
        Map<String, Object> row = db.queryOne(
                "SELECT COALESCE(SUM(CASE WHEN to_account_id=? THEN amount ELSE 0 END),0) "
                        + "- COALESCE(SUM(CASE WHEN from_account_id=? THEN amount ELSE 0 END),0) AS bal "
                        + "FROM record WHERE ledger_id=? AND (to_account_id=? OR from_account_id=?)",
                accountId, accountId, ledgerId, accountId, accountId);
        return Rows.lng(row, "bal", 0);
    }

    public long lifetimeSignedAmount(String ledgerId, String accountId) {
        // 备用：与余额同义
        return accountBalance(ledgerId, accountId);
    }

    public long assetRemainingUnits(String ledgerId, String assetId) {
        Map<String, Object> a = db.queryOne("SELECT total_units FROM asset WHERE id=?", assetId);
        long total = Rows.lng(a, "total_units", 0);
        Map<String, Object> sumRow = db.queryOne(
                "SELECT COALESCE(SUM(units),0) s FROM record WHERE ledger_id=? AND asset_id=? "
                        + "AND business_type='transfer' AND transfer_kind='asset_account'", ledgerId, assetId);
        return total - Rows.lng(sumRow, "s", 0);
    }

    public long assetRemainingCost(String ledgerId, String assetId) {
        Map<String, Object> a = db.queryOne("SELECT cost_amount FROM asset WHERE id=?", assetId);
        long cost = Rows.lng(a, "cost_amount", 0);
        Map<String, Object> sumRow = db.queryOne(
                "SELECT COALESCE(SUM(amount),0) s FROM record WHERE ledger_id=? AND asset_id=? "
                        + "AND business_type='transfer' AND transfer_kind='asset_account'", ledgerId, assetId);
        return cost - Rows.lng(sumRow, "s", 0);
    }

    public long liabilityRemainingPrincipal(String ledgerId, String liabilityId) {
        long open = signedSum(db.query(
                "SELECT amount FROM record WHERE ledger_id=? AND liability_id=? AND business_type='opening' "
                        + "AND opening_kind='liability'", ledgerId, liabilityId), "amount");
        long borrow = signedSum(db.query(
                "SELECT amount FROM record WHERE ledger_id=? AND liability_id=? AND business_type='transfer' "
                        + "AND transfer_kind='external_in'", ledgerId, liabilityId), "amount");
        long repaid = 0;
        for (Map<String, Object> r : db.query(
                "SELECT * FROM record WHERE ledger_id=? AND liability_id=? AND business_type='expense'",
                ledgerId, liabilityId)) {
            long principal;
            Long pa = Rows.lng(r, "principal_amount");
            if (pa != null) principal = pa;
            else principal = Rows.lng(r, "amount", 0) - Rows.lng(r, "interest_amount", 0);
            repaid += principal;
        }
        return open + borrow - repaid;
    }
}
