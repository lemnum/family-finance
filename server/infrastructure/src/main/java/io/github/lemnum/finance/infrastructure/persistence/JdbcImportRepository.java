package io.github.lemnum.finance.infrastructure.persistence;

import io.github.lemnum.finance.application.port.ImportRepository;
import io.github.lemnum.finance.application.port.SqlGateway;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;

/** ImportRepository 的 JDBC 实现（账单导入：规则 / 已导入行 / 批次）。 */
@Repository
public class JdbcImportRepository implements ImportRepository {

    private static final int CHUNK = 400;
    private final SqlGateway db;

    public JdbcImportRepository(SqlGateway db) {
        this.db = db;
    }

    @Override
    public List<Map<String, Object>> listLedgersOfMember(String userId) {
        return db.query(
                "SELECT l.id, l.name, l.created_at FROM ledger l "
                        + "JOIN ledger_member m ON m.ledger_id=l.id AND m.user_id=? AND m.status='active' AND m.deleted_seq=0 "
                        + "WHERE l.status='active' ORDER BY l.created_at ASC, l.id ASC",
                userId);
    }

    @Override
    public List<Map<String, Object>> listAccounts(String ledgerId) {
        return db.query(
                "SELECT id, name, tail_no FROM account WHERE ledger_id=? AND status='active' AND deleted_seq=0 "
                        + "ORDER BY created_at ASC, id ASC",
                ledgerId);
    }

    @Override
    public List<Map<String, Object>> listMembers(String ledgerId) {
        return db.query(
                "SELECT m.user_id AS user_id, "
                        + "CASE WHEN u.nickname IS NOT NULL AND TRIM(u.nickname)<>'' THEN u.nickname ELSE u.username END AS name "
                        + "FROM ledger_member m JOIN sys_user u ON u.id=m.user_id AND u.deleted_seq=0 "
                        + "WHERE m.ledger_id=? AND m.status='active' AND m.deleted_seq=0 "
                        + "ORDER BY m.joined_at ASC, m.user_id ASC",
                ledgerId);
    }

    @Override
    public List<Map<String, Object>> listCategories(String ledgerId) {
        return db.query(
                "SELECT id, direction, parent_id, name, sort_order FROM category "
                        + "WHERE ledger_id=? AND status='active' AND deleted_seq=0 ORDER BY direction, sort_order, name, id",
                ledgerId);
    }

    @Override
    public List<Map<String, Object>> listRules(String ledgerId, String userId) {
        return db.query(
                "SELECT id, ledger_id, rule_type, match_field, match_key, target_id, scope_user_id FROM import_rule "
                        + "WHERE ledger_id=? AND (scope_user_id='' OR scope_user_id=?) "
                        + "ORDER BY CASE WHEN scope_user_id='' THEN 0 ELSE 1 END, created_at ASC, id ASC",
                ledgerId, userId);
    }

    @Override
    public Map<String, Object> findRule(String ledgerId, String ruleType, String matchField, String matchKey,
                                        String scopeUserId) {
        return db.queryOne(
                "SELECT id, ledger_id, rule_type, match_field, match_key, target_id, scope_user_id FROM import_rule "
                        + "WHERE ledger_id=? AND rule_type=? AND match_field=? AND match_key=? AND scope_user_id=?",
                ledgerId, ruleType, matchField, matchKey, scopeUserId);
    }

    @Override
    public Map<String, Object> findRuleById(String ledgerId, String id) {
        return db.queryOne(
                "SELECT id, ledger_id, rule_type, match_field, match_key, target_id, scope_user_id FROM import_rule "
                        + "WHERE ledger_id=? AND id=?",
                ledgerId, id);
    }

    @Override
    public void insertRule(String id, String ledgerId, String ruleType, String matchField, String matchKey,
                           String targetId, String scopeUserId, String userId, long now) {
        db.update("INSERT INTO import_rule(id, ledger_id, rule_type, match_field, match_key, target_id, "
                        + "scope_user_id, created_by_user_id, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
                id, ledgerId, ruleType, matchField, matchKey, targetId, scopeUserId, userId, now, now);
    }

    @Override
    public void updateRule(String id, String targetId, long now) {
        db.update("UPDATE import_rule SET target_id=?, updated_at=? WHERE id=?", targetId, now, id);
    }

    @Override
    public int deleteRule(String ledgerId, String id) {
        return db.update("DELETE FROM import_rule WHERE ledger_id=? AND id=?", ledgerId, id);
    }

    @Override
    public List<Map<String, Object>> findItemsByKeys(String ledgerId, String source, List<String> keys) {
        if (keys == null || keys.isEmpty()) return new ArrayList<>();
        List<Map<String, Object>> out = new ArrayList<>();
        for (List<String> part : chunks(keys)) {
            String placeholders = String.join(",", Collections.nCopies(part.size(), "?"));
            List<Object> args = new ArrayList<>();
            args.add(ledgerId);
            args.add(source);
            args.addAll(part);
            out.addAll(db.query("SELECT * FROM import_item WHERE ledger_id=? AND source=? AND external_key IN ("
                    + placeholders + ")", args.toArray()));
        }
        return out;
    }

    @Override
    public Map<String, Object> findItemByKey(String ledgerId, String source, String key) {
        return db.queryOne(
                "SELECT * FROM import_item WHERE ledger_id=? AND source=? AND external_key=?", ledgerId, source, key);
    }

    @Override
    public List<Map<String, Object>> findExpenseItemsByExternalNos(String ledgerId, String source,
                                                                   List<String> externalNos) {
        if (externalNos == null || externalNos.isEmpty()) return new ArrayList<>();
        List<Map<String, Object>> out = new ArrayList<>();
        for (List<String> part : chunks(externalNos)) {
            String placeholders = String.join(",", Collections.nCopies(part.size(), "?"));
            List<Object> args = new ArrayList<>();
            args.add(ledgerId);
            args.add(source);
            args.addAll(part);
            out.addAll(db.query("SELECT * FROM import_item WHERE ledger_id=? AND source=? AND action='expense' "
                    + "AND record_logical_id IS NOT NULL AND external_no IN (" + placeholders + ")", args.toArray()));
        }
        return out;
    }

    @Override
    public void insertItem(String id, String batchId, String ledgerId, String source, String externalKey,
                           String externalNo, String action, String recordLogicalId, String businessDate,
                           Long amount, long now) {
        db.update("INSERT INTO import_item(id, batch_id, ledger_id, source, external_key, external_no, action, "
                        + "record_logical_id, business_date, amount, created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                id, batchId, ledgerId, source, externalKey, externalNo, action, recordLogicalId, businessDate,
                amount, now);
    }

    @Override
    public void updateItem(String id, String batchId, String action, String recordLogicalId, String businessDate,
                           Long amount, long now) {
        db.update("UPDATE import_item SET batch_id=?, action=?, record_logical_id=?, business_date=?, amount=?, "
                        + "created_at=? WHERE id=?",
                batchId, action, recordLogicalId, businessDate, amount, now, id);
    }

    @Override
    public void insertBatch(String id, String ledgerId, String source, String fileName, String periodStart,
                            String periodEnd, int totalRows, int importedRows, int skippedRows, int duplicateRows,
                            String actorUserId, String actorName, long now) {
        db.update("INSERT INTO import_batch(id, ledger_id, source, file_name, period_start, period_end, total_rows, "
                        + "imported_rows, skipped_rows, duplicate_rows, actor_user_id, actor_name_snapshot, created_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                id, ledgerId, source, fileName, periodStart, periodEnd, totalRows, importedRows, skippedRows,
                duplicateRows, actorUserId, actorName, now);
    }

    private static List<List<String>> chunks(List<String> values) {
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < values.size(); i += CHUNK) {
            out.add(values.subList(i, Math.min(values.size(), i + CHUNK)));
        }
        return out;
    }
}
