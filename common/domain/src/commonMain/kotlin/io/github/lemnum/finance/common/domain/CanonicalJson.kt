package io.github.lemnum.finance.common.domain

/**
 * 链上规范内容的文本规则（record hash 规范，见 docs/db/schema.md §3.3）：
 * - [quote]：JSON 字符串字面量转义（UTF-8 原文保留，控制字符转 \\uxxxx 小写十六进制）；
 * - [objectText]：按固定列顺序拼 {"col":value,...}，数值 / 布尔原样、null 原样、其余按字符串转义。
 *
 * 只负责规范文本的拼装；SHA-256 摘要由调用方（服务端）计算。
 */
object CanonicalJson {

    /** JSON 字符串字面量转义；null 输出字面量 null。 */
    @JvmStatic
    fun quote(value: String?): String {
        if (value == null) return "null"
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (c in value) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (c.code < 0x20) {
                        sb.append("\\u")
                        val hex = c.code.toString(16)
                        repeat(4 - hex.length) { sb.append('0') }
                        sb.append(hex)
                    } else {
                        sb.append(c)
                    }
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    /** 按列顺序拼规范 JSON 对象文本；columns 与 values 长度必须一致。 */
    @JvmStatic
    fun objectText(columns: Array<String>, values: Array<Any?>): String {
        require(columns.size == values.size) { "columns and values size mismatch" }
        val sb = StringBuilder(1024)
        sb.append('{')
        for (i in columns.indices) {
            if (i > 0) sb.append(',')
            sb.append('"').append(columns[i]).append("\":")
            val v = values[i]
            when {
                v == null -> sb.append("null")
                v is Number || v is Boolean -> sb.append(v.toString())
                else -> sb.append(quote(v.toString()))
            }
        }
        sb.append('}')
        return sb.toString()
    }
}
