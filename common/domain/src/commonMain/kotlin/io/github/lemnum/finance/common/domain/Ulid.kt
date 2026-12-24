package io.github.lemnum.finance.common.domain

/**
 * ULID 值对象的格式规则：48 位毫秒时间戳 + 80 位随机数 -> 26 位 Crockford Base32。
 *
 * 随机源由调用方提供（服务端传 SecureRandom 生成的 10 字节），
 * 本对象只负责编码规则，保证各端生成的 ID 形态一致、可排序。
 */
object Ulid {

    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private const val TIME_CHARS = 10
    private const val TOTAL_CHARS = 26
    private const val RANDOM_BYTES = 10

    @JvmStatic
    fun generate(timestampMillis: Long, randomBytes: ByteArray): String {
        require(randomBytes.size == RANDOM_BYTES) { "randomBytes must be 10 bytes" }
        require(timestampMillis >= 0L) { "timestampMillis must not be negative" }
        val out = CharArray(TOTAL_CHARS)
        var ts = timestampMillis
        for (i in TIME_CHARS - 1 downTo 0) {
            out[i] = ALPHABET[(ts and 31L).toInt()]
            ts = ts ushr 5
        }
        var bitBuf = 0
        var bits = 0
        var idx = TIME_CHARS
        for (b in randomBytes) {
            bitBuf = (bitBuf shl 8) or (b.toInt() and 0xff)
            bits += 8
            while (bits >= 5 && idx < TOTAL_CHARS) {
                bits -= 5
                out[idx++] = ALPHABET[(bitBuf ushr bits) and 31]
            }
        }
        while (idx < TOTAL_CHARS) out[idx++] = ALPHABET[0]
        return out.concatToString()
    }
}
