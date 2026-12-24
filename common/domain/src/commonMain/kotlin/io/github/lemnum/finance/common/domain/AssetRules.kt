package io.github.lemnum.finance.common.domain

/**
 * 资产提取（只卖不买）金额规则。
 *
 * - 清仓（units == remainingUnits）时取剩余成本兜尾差；
 * - 否则按 HALF_UP 分摊：`round_half_up(cost_amount * units / total_units)`；
 * - 分摊结果不得超过剩余成本。
 */
object AssetRules {

    @JvmStatic
    fun extractionCost(
        units: Long,
        remainingUnits: Long,
        remainingCost: Long,
        totalUnits: Long,
        costAmount: Long,
    ): Long {
        var cost = if (units == remainingUnits) {
            Money.of(remainingCost).cents
        } else {
            Money.of(costAmount).multiply(units).divideHalfUp(totalUnits).cents
        }
        if (cost > remainingCost) cost = remainingCost
        return cost
    }
}
