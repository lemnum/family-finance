package io.github.lemnum.finance.application.domain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 流水写入草稿（对应 record 表 §3.1 全部列；snapshot 字段在服务层填充）。 */
public class RecordDraft {
    public String id;
    public String ledgerId;
    public String businessType;
    public String recordRole = "normal";
    public String logicalRecordId;
    public String operationId;
    public String reversalOf;
    public String refundOf;
    public String actorUserId;
    public String actorNameSnapshot;
    public String ownerUserId;
    public String ownerNameSnapshot;
    public String categoryId;
    public String categoryNameSnapshot;
    public String categoryPathSnapshot;
    public String tagSnapshotsJson = "[]";
    public String fromAccountId;
    public String fromAccountNameSnapshot;
    public String fromAccountTailSnapshot;
    public String toAccountId;
    public String toAccountNameSnapshot;
    public String toAccountTailSnapshot;
    public String assetId;
    public String assetNameSnapshot;
    public String liabilityId;
    public String liabilityNameSnapshot;
    public String transferKind;
    public String openingKind;
    public long amount;
    public Long principalAmount;
    public Long interestAmount;
    public String businessDate;
    public long createdAt;
    public String remarkSnapshot;
    public Long units;
    public String planId;
    public String planDirection;
    public Long occurrenceNo;
    public Long periodNo;
    public String specialFlag;
    public String splitGroup;
    public String attachmentHash;

    public static final String[] COLUMNS = {
            "id", "ledger_id", "business_type", "record_role", "logical_record_id", "operation_id",
            "reversal_of", "refund_of", "actor_user_id", "actor_name_snapshot",
            "owner_user_id", "owner_name_snapshot", "category_id", "category_name_snapshot",
            "category_path_snapshot", "tag_snapshots_json", "from_account_id",
            "from_account_name_snapshot", "from_account_tail_snapshot", "to_account_id",
            "to_account_name_snapshot", "to_account_tail_snapshot", "asset_id", "asset_name_snapshot",
            "liability_id", "liability_name_snapshot", "transfer_kind", "opening_kind", "amount",
            "principal_amount", "interest_amount", "business_date", "created_at", "remark_snapshot",
            "units", "plan_id", "plan_direction", "occurrence_no", "period_no", "special_flag",
            "split_group", "attachment_hash"
    };

    /** 按 §3.1 固定列顺序取值（hash 规范内容同序）。 */
    public Object[] contentValues() {
        return new Object[]{
                id, ledgerId, businessType, recordRole, logicalRecordId, operationId,
                reversalOf, refundOf, actorUserId, actorNameSnapshot,
                ownerUserId, ownerNameSnapshot, categoryId, categoryNameSnapshot,
                categoryPathSnapshot, tagSnapshotsJson, fromAccountId,
                fromAccountNameSnapshot, fromAccountTailSnapshot, toAccountId,
                toAccountNameSnapshot, toAccountTailSnapshot, assetId, assetNameSnapshot,
                liabilityId, liabilityNameSnapshot, transferKind, openingKind, amount,
                principalAmount, interestAmount, businessDate, createdAt, remarkSnapshot,
                units, planId, planDirection, occurrenceNo, periodNo, specialFlag,
                splitGroup, attachmentHash
        };
    }

    public Map<String, Object> toRow() {
        Map<String, Object> row = new LinkedHashMap<>();
        Object[] vals = contentValues();
        for (int i = 0; i < COLUMNS.length; i++) row.put(COLUMNS[i], vals[i]);
        return row;
    }

    /** 从数据库行（或 RecordView 中间结构）复制业务字段构造草稿。 */
    public static RecordDraft fromRow(Map<String, Object> row) {
        RecordDraft d = new RecordDraft();
        d.id = Rows.str(row, "id");
        d.ledgerId = Rows.str(row, "ledger_id");
        d.businessType = Rows.str(row, "business_type");
        d.recordRole = Rows.str(row, "record_role");
        d.logicalRecordId = Rows.str(row, "logical_record_id");
        d.operationId = Rows.str(row, "operation_id");
        d.reversalOf = Rows.str(row, "reversal_of");
        d.refundOf = Rows.str(row, "refund_of");
        d.actorUserId = Rows.str(row, "actor_user_id");
        d.actorNameSnapshot = Rows.str(row, "actor_name_snapshot");
        d.ownerUserId = Rows.str(row, "owner_user_id");
        d.ownerNameSnapshot = Rows.str(row, "owner_name_snapshot");
        d.categoryId = Rows.str(row, "category_id");
        d.categoryNameSnapshot = Rows.str(row, "category_name_snapshot");
        d.categoryPathSnapshot = Rows.str(row, "category_path_snapshot");
        d.tagSnapshotsJson = Rows.str(row, "tag_snapshots_json");
        d.fromAccountId = Rows.str(row, "from_account_id");
        d.fromAccountNameSnapshot = Rows.str(row, "from_account_name_snapshot");
        d.fromAccountTailSnapshot = Rows.str(row, "from_account_tail_snapshot");
        d.toAccountId = Rows.str(row, "to_account_id");
        d.toAccountNameSnapshot = Rows.str(row, "to_account_name_snapshot");
        d.toAccountTailSnapshot = Rows.str(row, "to_account_tail_snapshot");
        d.assetId = Rows.str(row, "asset_id");
        d.assetNameSnapshot = Rows.str(row, "asset_name_snapshot");
        d.liabilityId = Rows.str(row, "liability_id");
        d.liabilityNameSnapshot = Rows.str(row, "liability_name_snapshot");
        d.transferKind = Rows.str(row, "transfer_kind");
        d.openingKind = Rows.str(row, "opening_kind");
        d.amount = Rows.lng(row, "amount", 0);
        d.principalAmount = Rows.lng(row, "principal_amount");
        d.interestAmount = Rows.lng(row, "interest_amount");
        d.businessDate = Rows.str(row, "business_date");
        d.createdAt = Rows.lng(row, "created_at", 0);
        d.remarkSnapshot = Rows.str(row, "remark_snapshot");
        d.units = Rows.lng(row, "units");
        d.planId = Rows.str(row, "plan_id");
        d.planDirection = Rows.str(row, "plan_direction");
        d.occurrenceNo = Rows.lng(row, "occurrence_no");
        d.periodNo = Rows.lng(row, "period_no");
        d.specialFlag = Rows.str(row, "special_flag");
        d.splitGroup = Rows.str(row, "split_group");
        d.attachmentHash = Rows.str(row, "attachment_hash");
        return d;
    }
}
