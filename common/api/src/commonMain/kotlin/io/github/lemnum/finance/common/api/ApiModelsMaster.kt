package io.github.lemnum.finance.common.api

/** 主数据契约视图（类别 / 标签 / 账户 / 资产 / 负债）。 */

data class CategoryView(
    val id: String,
    val direction: String,
    val parentId: String?,
    val name: String,
    val color: String?,
    val sortOrder: Int,
    val status: String,
    val children: List<CategoryView>,
)

data class TagView(val id: String, val name: String, val color: String?)

data class TagRefView(val id: String, val name: String)

data class AccountView(
    val id: String,
    val name: String,
    val type: String,
    val tailNo: String?,
    val currency: String,
    val creditLimit: Long?,
    val status: String,
    val remark: String?,
    val balance: Long,
    val hasOpening: Boolean,
    val createdAt: Long?,
    val updatedAt: Long?,
)

data class AssetView(
    val id: String,
    val name: String,
    val assetType: String,
    val code: String?,
    val costAmount: Long,
    val totalUnits: Long,
    val unitLabel: String?,
    val startDate: String?,
    val endDate: String?,
    val expectedReturn: Long?,
    val status: String,
    val accountId: String?,
    val excludeFromNetWorth: Boolean,
    val remark: String?,
    val remainingUnits: Long,
    val remainingCost: Long,
    val createdAt: Long?,
    val updatedAt: Long?,
)

data class LiabilityView(
    val id: String,
    val name: String,
    val liabilityType: String,
    val initialPrincipal: Long,
    val remainingPrincipal: Long,
    val accountId: String?,
    val ownerUserId: String?,
    val startDate: String?,
    val endDate: String?,
    val status: String,
    val remark: String?,
    val createdAt: Long?,
    val updatedAt: Long?,
)
