package io.github.lemnum.finance.common.api

/** 首页 / 统计 / 预算对比 / 配置事件 / 链校验契约视图。 */

data class MonthRangeView(val from: String?, val to: String?)

data class PropertySummaryView(
    val activeTotal: Long,
    val illiquidTotal: Long,
    val liabilityTotal: Long,
    val netWorth: Long,
    val totalAssets: Long,
)

data class BudgetAlertView(
    val categoryId: String?,
    val categoryName: String?,
    val budgetAmount: Long,
    val actualAmount: Long,
    val exceeded: Boolean,
)

data class HomeView(
    val month: String,
    val income: Long,
    val expense: Long,
    val net: Long,
    val principalPortion: Long,
    val interestPortion: Long,
    val refundTotal: Long,
    val investmentLoss: Long,
    val property: PropertySummaryView,
    val pendingCount: Int,
    val pendings: List<PendingView>,
    val dueSoon: List<PendingView>,
    val budgetAlerts: List<BudgetAlertView>,
    val recentRecords: List<RecordView>,
    val generatedAt: Long,
)

data class StatsSummaryView(
    val range: MonthRangeView,
    val expenseBasis: String,
    val income: Long,
    val expense: Long,
    val net: Long,
    val expenseCash: Long,
    val expenseAccounting: Long,
    val refundTotal: Long,
    val principalPortion: Long,
    val interestPortion: Long,
    val investmentLoss: Long,
    val recordCount: Long,
    val backfillCount: Long,
)

data class CategoryStatItem(
    val categoryId: String?,
    val name: String?,
    val path: String?,
    val color: String?,
    val direction: String,
    val amount: Long,
    val refundAmount: Long,
    val netAmount: Long,
    val ratio: Double,
    val recordCount: Long,
)

data class CategoryStatsView(
    val direction: String,
    val expenseBasis: String,
    val total: Long,
    val items: List<CategoryStatItem>,
)

data class TrendPoint(val key: String, val income: Long, val expense: Long, val net: Long)

data class TrendView(
    val granularity: String,
    val expenseBasis: String,
    val points: List<TrendPoint>,
)

data class OwnerStatItem(
    val ownerUserId: String?,
    val ownerName: String?,
    val income: Long,
    val expense: Long,
    val net: Long,
    val recordCount: Long,
)

data class OwnerStatsView(val expenseBasis: String, val items: List<OwnerStatItem>)

data class PropertyAccountItem(val id: String, val name: String, val type: String, val balance: Long)

data class PropertyAssetItem(
    val id: String,
    val name: String,
    val assetType: String,
    val remainingUnits: Long,
    val totalUnits: Long,
    val remainingCost: Long,
    val excludeFromNetWorth: Boolean,
)

data class PropertyLiabilityItem(
    val id: String,
    val name: String,
    val liabilityType: String,
    val remainingPrincipal: Long,
)

data class PropertyView(
    val activeTotal: Long,
    val accounts: List<PropertyAccountItem>,
    val illiquidTotal: Long,
    val assets: List<PropertyAssetItem>,
    val liabilityTotal: Long,
    val liabilities: List<PropertyLiabilityItem>,
    val netWorth: Long,
    val generatedAt: Long,
)

data class BudgetVsActualItem(
    val budgetId: String,
    val direction: String,
    val categoryId: String?,
    val categoryName: String?,
    val parentCategoryId: String?,
    val budgetAmount: Long,
    val actualAmount: Long,
    val diff: Long,
    val ratio: Double?,
    val exceeded: Boolean,
)

data class BudgetVsActualView(
    val periodType: String,
    val periodKey: String,
    val items: List<BudgetVsActualItem>,
)

data class EventView(
    val id: String,
    val action: String,
    val actorUserId: String?,
    val actorName: String?,
    val targetType: String?,
    val targetId: String?,
    val before: Any?,
    val after: Any?,
    val createdAt: Long,
)

data class ChainVerifyView(
    val ok: Boolean,
    val checkedFromSeq: Long,
    val checkedToSeq: Long,
    val totalRecords: Long,
    val headSeq: Long,
    val headHash: String?,
    val firstBrokenSeq: Long?,
    val message: String?,
    val verifiedAt: Long,
)
