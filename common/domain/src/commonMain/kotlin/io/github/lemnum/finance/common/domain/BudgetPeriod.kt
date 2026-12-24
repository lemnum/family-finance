package io.github.lemnum.finance.common.domain

/**
 * 预算期间键规则：`periodType ∈ {month, year}`；
 * month 的 `periodKey` 为 `YYYY-MM`（月份 01..12），year 的 `periodKey` 为 `YYYY`。
 */
object BudgetPeriod {

    const val MONTH: String = "month"
    const val YEAR: String = "year"

    @JvmField
    val TYPES: List<String> = listOf(MONTH, YEAR)

    private val MONTH_KEY = Regex("^\\d{4}-(0[1-9]|1[0-2])$")
    private val YEAR_KEY = Regex("^\\d{4}$")

    @JvmStatic
    fun isValidType(periodType: String?): Boolean = periodType == MONTH || periodType == YEAR

    @JvmStatic
    fun isValidKey(periodType: String?, periodKey: String?): Boolean {
        if (periodKey == null) return false
        return when (periodType) {
            MONTH -> MONTH_KEY.matches(periodKey)
            YEAR -> YEAR_KEY.matches(periodKey)
            else -> false
        }
    }

    /** 类型与键同时合法。 */
    @JvmStatic
    fun isValid(periodType: String?, periodKey: String?): Boolean =
        isValidType(periodType) && isValidKey(periodType, periodKey)
}
