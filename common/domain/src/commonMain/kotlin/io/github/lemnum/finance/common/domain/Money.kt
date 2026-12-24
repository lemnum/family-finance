package io.github.lemnum.finance.common.domain

/**
 * 金额值对象：内部以「分」为单位的整数表示（long），避免浮点误差。
 * 业务约束（正负、范围）由上层按场景校验，这里只提供纯算术与舍入规则。
 */
class Money private constructor(val cents: Long) : Comparable<Money> {

    operator fun plus(other: Money): Money = Money(cents + other.cents)

    operator fun minus(other: Money): Money = Money(cents - other.cents)

    operator fun unaryMinus(): Money = Money(-cents)

    fun multiply(factor: Long): Money = Money(cents * factor)

    /** 金额除以整数，四舍五入（HALF_UP）。 */
    fun divideHalfUp(divisor: Long): Money = Money(roundHalfUpDiv(cents, divisor))

    fun isZero(): Boolean = cents == 0L

    fun isPositive(): Boolean = cents > 0L

    fun isNegative(): Boolean = cents < 0L

    override fun compareTo(other: Money): Int = cents.compareTo(other.cents)

    override fun equals(other: Any?): Boolean = other is Money && other.cents == cents

    override fun hashCode(): Int = cents.hashCode()

    override fun toString(): String = "Money($cents)"

    companion object {
        @JvmStatic
        fun of(cents: Long): Money = Money(cents)

        @JvmStatic
        fun zero(): Money = Money(0L)

        /**
         * 四舍五入整除：roundHalfUpDiv(numerator, denominator)。
         * 与旧服务端实现保持完全一致的整数公式，避免分摊结果漂移。
         */
        @JvmStatic
        fun roundHalfUpDiv(numerator: Long, denominator: Long): Long =
            (numerator * 2 + denominator) / (denominator * 2)
    }
}
