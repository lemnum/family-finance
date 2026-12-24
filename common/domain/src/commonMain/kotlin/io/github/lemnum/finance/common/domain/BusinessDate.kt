package io.github.lemnum.finance.common.domain

/**
 * 业务日期值对象：用户选定的日历日（不含时刻、不含时区）。
 *
 * 规则与 java.time.LocalDate 对齐：
 * - 文本格式严格 yyyy-MM-dd，只接受 1..9999 年的合法日历日；
 * - plusMonths 目标月无该日时收敛到月末（01-31 加 1 月 => 02-28/02-29）；
 * - 内部以 1970-01-01 起算的 epochDay 表示，纯 Kotlin 实现，不依赖平台日期库。
 */
class BusinessDate private constructor(
    val year: Int,
    val month: Int,
    val day: Int,
) : Comparable<BusinessDate> {

    /** 距 1970-01-01 的天数（1970-01-01 为 0）。 */
    val epochDay: Long = daysFromCivil(year, month, day)

    fun plusDays(days: Long): BusinessDate = ofEpochDay(epochDay + days)

    /** 按月推进；目标月无原日号时取月末。 */
    fun plusMonths(months: Int): BusinessDate {
        val total = year.toLong() * 12L + (month - 1) + months
        val newYear = floorDiv(total, 12L).toInt()
        val newMonth = (total - newYear.toLong() * 12L).toInt() + 1
        val newDay = minOf(day, daysInMonth(newYear, newMonth))
        val result = of(newYear, newMonth, newDay)
        require(result != null) { "business date out of range: $newYear-$newMonth-$newDay" }
        return result
    }

    fun isBefore(other: BusinessDate): Boolean = epochDay < other.epochDay

    fun isAfter(other: BusinessDate): Boolean = epochDay > other.epochDay

    override fun compareTo(other: BusinessDate): Int = epochDay.compareTo(other.epochDay)

    override fun equals(other: Any?): Boolean = other is BusinessDate && other.epochDay == epochDay

    override fun hashCode(): Int = epochDay.hashCode()

    override fun toString(): String =
        pad(year, 4) + "-" + pad(month, 2) + "-" + pad(day, 2)

    companion object {
        /** 校验并构造；年月日非法返回 null。 */
        @JvmStatic
        fun of(year: Int, month: Int, day: Int): BusinessDate? {
            if (year < 1 || year > 9999) return null
            if (month < 1 || month > 12) return null
            if (day < 1 || day > daysInMonth(year, month)) return null
            return BusinessDate(year, month, day)
        }

        /** 严格解析 yyyy-MM-dd；格式或日期非法返回 null。 */
        @JvmStatic
        fun parse(text: String?): BusinessDate? {
            if (text == null || text.length != 10) return null
            if (text[4] != '-' || text[7] != '-') return null
            val year = digits(text, 0, 4) ?: return null
            val month = digits(text, 5, 2) ?: return null
            val day = digits(text, 8, 2) ?: return null
            return of(year, month, day)
        }

        /** 由 UTC 毫秒 + 时区偏移（秒）取当地日历日。 */
        @JvmStatic
        fun fromEpochMillis(epochMillis: Long, zoneOffsetSeconds: Int): BusinessDate {
            val localSeconds = floorDiv(epochMillis, 1000L) + zoneOffsetSeconds
            return ofEpochDay(floorDiv(localSeconds, 86400L))
        }

        /** 由 epochDay 还原；超出 1..9999 年范围抛 IllegalArgumentException。 */
        @JvmStatic
        fun ofEpochDay(epochDay: Long): BusinessDate {
            val z = epochDay + 719468L
            val era = floorDiv(z, 146097L)
            val doe = z - era * 146097L
            val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
            val y = yoe + era * 400
            val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
            val mp = (5 * doy + 2) / 153
            val d = doy - (153 * mp + 2) / 5 + 1
            val m = mp + (if (mp < 10) 3 else -9)
            val year = y + (if (m <= 2) 1 else 0)
            val result = of(year.toInt(), m.toInt(), d.toInt())
            require(result != null) { "epochDay out of range: $epochDay" }
            return result
        }
    }
}

private fun floorDiv(a: Long, b: Long): Long {
    var q = a / b
    if ((a % b != 0L) && ((a < 0) != (b < 0))) q -= 1
    return q
}

private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
    val y = year.toLong() - (if (month <= 2) 1 else 0)
    val era = floorDiv(y, 400L)
    val yoe = y - era * 400
    val doy = (153 * (month + (if (month > 2) -3 else 9)) + 2) / 5 + day - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146097L + doe - 719468L
}

private fun isLeapYear(year: Int): Boolean =
    year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)

private fun daysInMonth(year: Int, month: Int): Int = when (month) {
    1, 3, 5, 7, 8, 10, 12 -> 31
    4, 6, 9, 11 -> 30
    2 -> if (isLeapYear(year)) 29 else 28
    else -> 0
}

private fun digits(text: String, start: Int, length: Int): Int? {
    var value = 0
    for (i in start until start + length) {
        val c = text[i]
        if (c !in '0'..'9') return null
        value = value * 10 + (c - '0')
    }
    return value
}

private fun pad(value: Int, width: Int): String {
    val s = value.toString()
    return if (s.length >= width) s else "0".repeat(width - s.length) + s
}
