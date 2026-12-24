package io.github.lemnum.finance.common.business

/**
 * 金额输入/展示的跨端口径（金额内部一律用「分」的整数）：
 * 用户输入「元」文本解析为分、分格式化为带千分位的两位小数。
 * 与小程序 `utils/format.js` 的 `yuanToFen` / `money` 语义一致。
 */
object MoneyInput {

    private val YUAN = Regex("^-?\\d+(\\.\\d{1,2})?$")

    /** 元文本 → 分；格式非法返回 null（最多两位小数、不允许千分位与空白）。 */
    @JvmStatic
    fun parseCents(text: String?): Long? {
        if (text == null) return null
        val s = text.trim()
        if (!YUAN.matches(s)) return null
        val negative = s.startsWith("-")
        val body = if (negative) s.substring(1) else s
        val dot = body.indexOf('.')
        val yuanPart = if (dot >= 0) body.substring(0, dot) else body
        val fracPart = if (dot >= 0) body.substring(dot + 1) else ""
        val yuan = yuanPart.toLongOrNull() ?: return null
        val cents = when (fracPart.length) {
            0 -> 0L
            1 -> (fracPart[0] - '0') * 10L
            else -> (fracPart[0] - '0') * 10L + (fracPart[1] - '0')
        }
        val value = yuan * 100 + cents
        return if (negative) -value else value
    }

    /** 正数金额（> 0 分）；非法或 ≤ 0 返回 null。 */
    @JvmStatic
    fun positiveCents(text: String?): Long? {
        val v = parseCents(text) ?: return null
        return if (v > 0) v else null
    }

    /** 分 → 千分位金额文本，如 1234567 → `12,345.67`；负数带前置 `-`。 */
    @JvmStatic
    fun formatCents(cents: Long): String {
        val negative = cents < 0
        val abs = if (negative) -cents else cents
        val yuan = abs / 100
        val frac = (abs % 100).toString().padStart(2, '0')
        val digits = yuan.toString()
        val sb = StringBuilder()
        for (i in digits.indices) {
            if (i > 0 && (digits.length - i) % 3 == 0) sb.append(',')
            sb.append(digits[i])
        }
        sb.append('.').append(frac)
        return if (negative) "-$sb" else sb.toString()
    }
}
