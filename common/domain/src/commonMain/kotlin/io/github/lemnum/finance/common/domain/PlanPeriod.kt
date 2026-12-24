package io.github.lemnum.finance.common.domain

/** 长期计划 / 预算的周期枚举，code 与接口及数据库存储值一致。 */
enum class PlanPeriod(val code: String, val months: Int) {
    MONTH("month", 1),
    QUARTER("quarter", 3),
    YEAR("year", 12);

    companion object {
        /** 未知 code 返回 null，由调用方按业务错误码抛出。 */
        @JvmStatic
        fun fromCode(code: String?): PlanPeriod? = entries.firstOrNull { it.code == code }
    }
}
