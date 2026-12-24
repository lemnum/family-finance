package io.github.lemnum.finance.common.domain

/** 长期计划系列头状态（与 plan.status 取值一致）。 */
enum class PlanStatus(val code: String) {
    ACTIVE("active"),
    PAUSED("paused"),
    ENDED("ended");

    companion object {
        @JvmStatic
        fun fromCode(code: String?): PlanStatus? = entries.firstOrNull { it.code == code }
    }
}

/** 待办状态（与 pending.status 取值一致）。 */
enum class PendingStatus(val code: String) {
    PENDING("pending"),
    FROZEN("frozen"),
    CONFIRMED("confirmed"),
    SKIPPED("skipped");

    companion object {
        @JvmStatic
        fun fromCode(code: String?): PendingStatus? = entries.firstOrNull { it.code == code }
    }
}

/**
 * 计划周期推进规则（系列头 + 待办滚动 + 恢复顺延）。
 *
 * 规则见 docs/domain/domain-model.md §4.5：
 * - 下一笔日期 = 当前业务日期按周期推进 1 期（目标月无该日取月末）；
 * - 恢复顺延：取最小 k ≥ 0 使 advance(冻结日, period, k) ≥ today，游标同加 k；
 * - 有期号系列：nextPeriod = periodNo + 1，超过 totalPeriods 即结束。
 */
object PlanCycle {

    private const val MAX_CATCH_UP = 100_000

    /** 按期预设允许显式清空的字段名（amount / direction / 类别必填不可清）。 */
    @JvmField
    val CLEARABLE_PRESET_FIELDS: List<String> = listOf(
        "tags", "account_id", "owner_user_id", "remark",
        "liability_id", "principal_amount", "interest_amount", "category_id",
    )

    /** 按周期推进 n 期。 */
    @JvmStatic
    fun advance(period: PlanPeriod, date: BusinessDate, steps: Int): BusinessDate =
        date.plusMonths(period.months * steps)

    /** 按周期推进 n 期（业务日期文本入出）。日期非法抛 IllegalArgumentException。 */
    @JvmStatic
    fun advanceText(period: PlanPeriod, businessDate: String, steps: Int): String {
        val date = BusinessDate.parse(businessDate)
            ?: throw IllegalArgumentException("invalid business date: $businessDate")
        return advance(period, date, steps).toString()
    }

    /** 恢复顺延步数 k：最小非负整数使推进后日期不早于今天（封顶 100000 防病态循环）。 */
    @JvmStatic
    fun resumeShift(period: PlanPeriod, anchor: BusinessDate, today: BusinessDate): Int {
        var k = 0
        while (k < MAX_CATCH_UP && advance(period, anchor, k).isBefore(today)) k++
        return k
    }

    /** 下一待办序号（内部游标 occurrence_no 恒 +1）。 */
    @JvmStatic
    fun nextOccurrence(currentOccurrence: Int): Int = currentOccurrence + 1

    /** 下一期号；无期号系列保持 null。 */
    @JvmStatic
    fun nextPeriodNo(currentPeriodNo: Int?): Int? = currentPeriodNo?.plus(1)

    /** 期号超过总期数 → 系列应结束（无限期或未启用期号时恒 false）。 */
    @JvmStatic
    fun exceedsTotal(periodNo: Int?, totalPeriods: Int?): Boolean =
        periodNo != null && totalPeriods != null && periodNo > totalPeriods
}
