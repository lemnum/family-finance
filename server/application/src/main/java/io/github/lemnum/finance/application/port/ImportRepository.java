package io.github.lemnum.finance.application.port;

import java.util.List;
import java.util.Map;

/** 账单导入所需的取数与落库端口（实现见 infrastructure 的 JdbcImportRepository）。 */
public interface ImportRepository {

    /** 当前用户为 active 成员且未归档的账本（id, name, created_at），按创建时间升序。 */
    List<Map<String, Object>> listLedgersOfMember(String userId);

    /** 账本 active 账户：id, name, tail_no。 */
    List<Map<String, Object>> listAccounts(String ledgerId);

    /** 账本 active 成员：user_id, name（昵称优先，空则用户名）。 */
    List<Map<String, Object>> listMembers(String ledgerId);

    /** 账本 active 类别：id, direction, parent_id, name, sort_order。 */
    List<Map<String, Object>> listCategories(String ledgerId);

    // ---------- 映射记忆规则（scopeUserId = "" 账本共享；非空 = 仅该用户） ----------

    /** 账本内对 userId 可见可用的规则：共享规则在前、自己的私有规则在后（后者覆盖同键共享规则）。 */
    List<Map<String, Object>> listRules(String ledgerId, String userId);

    Map<String, Object> findRule(String ledgerId, String ruleType, String matchField, String matchKey,
                                 String scopeUserId);

    Map<String, Object> findRuleById(String ledgerId, String id);

    void insertRule(String id, String ledgerId, String ruleType, String matchField, String matchKey, String targetId,
                    String scopeUserId, String userId, long now);

    void updateRule(String id, String targetId, long now);

    int deleteRule(String ledgerId, String id);

    // ---------- 已导入行（去重与追溯） ----------

    /** 按 external_key 批量取已导入行（分片查询，避免超 SQLite 变量上限）。 */
    List<Map<String, Object>> findItemsByKeys(String ledgerId, String source, List<String> keys);

    Map<String, Object> findItemByKey(String ledgerId, String source, String key);

    /** 按平台交易单号找已入账的支出行（退款行反查原单用）。 */
    List<Map<String, Object>> findExpenseItemsByExternalNos(String ledgerId, String source, List<String> externalNos);

    void insertItem(String id, String batchId, String ledgerId, String source, String externalKey, String externalNo,
                    String action, String recordLogicalId, String businessDate, Long amount, long now);

    void updateItem(String id, String batchId, String action, String recordLogicalId, String businessDate,
                    Long amount, long now);

    // ---------- 导入批次 ----------

    void insertBatch(String id, String ledgerId, String source, String fileName, String periodStart, String periodEnd,
                     int totalRows, int importedRows, int skippedRows, int duplicateRows,
                     String actorUserId, String actorName, long now);
}
