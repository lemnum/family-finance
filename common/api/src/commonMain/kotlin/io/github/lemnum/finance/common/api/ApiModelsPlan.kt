package io.github.lemnum.finance.common.api

/** 长期计划 / 按期预设 / 待办 / 预算契约视图。 */

/** 待办取值来源（仅界面展示用）。 */
data class PendingSourceView(
    val usedPreset: Boolean,
    val presetId: String?,
    val inheritedFromRecordId: String?,
    val inheritedFromPendingId: String?,
)

data class PendingView(
    val id: String,
    val ledgerId: String?,
    val planId: String?,
    val planName: String?,
    val direction: String,
    val occurrenceNo: Long?,
    val periodNo: Long?,
    val businessDate: String?,
    val amount: Long,
    val categoryId: String?,
    val categoryName: String?,
    val categoryPath: String?,
    val accountId: String?,
    val accountName: String?,
    val ownerUserId: String?,
    val ownerName: String?,
    val tagIds: List<String>,
    val remark: String?,
    val liabilityId: String?,
    val principalAmount: Long?,
    val interestAmount: Long?,
    val status: String,
    val source: PendingSourceView,
    val createdAt: Long?,
    val updatedAt: Long?,
)

data class PlanView(
    val id: String,
    val name: String,
    val direction: String,
    val period: String,
    val totalPeriods: Long?,
    val periodNo: Long?,
    val occurrenceNo: Long?,
    val status: String,
    val pausedAt: Long?,
    val remindEnabled: Boolean,
    val createdAt: Long?,
    val updatedAt: Long?,
    val currentPending: PendingView?,
)

data class PresetView(
    val id: String,
    val planId: String,
    val periodNo: Long?,
    val occurrenceNo: Long?,
    val amount: Long?,
    val categoryId: String?,
    val accountId: String?,
    val ownerUserId: String?,
    val tagIds: List<String>?,
    val remark: String?,
    val liabilityId: String?,
    val principalAmount: Long?,
    val interestAmount: Long?,
    val clearedFields: List<String>,
    val updatedAt: Long?,
)

data class BudgetView(
    val id: String,
    val periodType: String,
    val periodKey: String,
    val direction: String,
    val categoryId: String?,
    val amount: Long,
)

/** `POST /plans` 响应：新建系列头 + 首条待办。 */
data class PlanCreateResult(val plan: PlanView, val pending: PendingView)

/** `POST /pendings/{id}/confirm` 响应。 */
data class PendingConfirmResult(
    val record: RecordView,
    val nextPending: PendingView?,
    val plan: PlanView,
)

/** `POST /pendings/{id}/skip` 响应。 */
data class PendingSkipResult(
    val skipped: PendingView,
    val nextPending: PendingView?,
    val plan: PlanView,
)
