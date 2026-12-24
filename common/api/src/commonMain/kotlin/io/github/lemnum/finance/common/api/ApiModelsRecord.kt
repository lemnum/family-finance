package io.github.lemnum.finance.common.api

/** 流水契约视图（字段与 RecordSupport.recordView 输出一致）。 */

data class RecordView(
    val id: String,
    val ledgerId: String,
    val seq: Long,
    val businessType: String,
    val recordRole: String,
    val logicalRecordId: String?,
    val operationId: String?,
    val reversalOf: String?,
    val refundOf: String?,
    val amount: Long,
    val principalAmount: Long?,
    val interestAmount: Long?,
    val businessDate: String,
    val createdAt: Long,
    val actorUserId: String?,
    val actorName: String?,
    val ownerUserId: String?,
    val ownerName: String?,
    val categoryId: String?,
    val categoryName: String?,
    val categoryPath: String?,
    val tags: List<TagRefView>,
    val fromAccount: AccountRefView?,
    val toAccount: AccountRefView?,
    val assetId: String?,
    val assetName: String?,
    val units: Long?,
    val liabilityId: String?,
    val liabilityName: String?,
    val transferKind: String?,
    val openingKind: String?,
    val remark: String?,
    val specialFlag: String?,
    val planId: String?,
    val planDirection: String?,
    val occurrenceNo: Long?,
    val periodNo: Long?,
)

data class RecordHistoryView(
    val operationId: String?,
    val createdAt: Long,
    val actorUserId: String?,
    val actorName: String?,
    val reversal: RecordView?,
    val correction: RecordView?,
    val periodShifted: Boolean,
)

data class RecordDetailView(
    val logicalRecordId: String,
    val effective: RecordView?,
    val refundedAmount: Long,
    val refundableAmount: Long?,
    val refunds: List<RecordView>,
    val history: List<RecordHistoryView>,
)
