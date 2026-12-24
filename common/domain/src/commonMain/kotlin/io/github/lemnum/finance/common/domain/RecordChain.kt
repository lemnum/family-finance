package io.github.lemnum.finance.common.domain

/**
 * 流水 hash 链与有效态解析规则（客户端与服务端共享）。
 *
 * - 链摘要：`lowerHex(SHA256(ascii(seq) + contentJson + prevHash))`；
 * - 有效态：同一 logicalRecordId 下，取未被任何 reversal 指向的 normal / correction 中最后一条；
 *   已删除（被冲销且无更正）时该 logicalRecordId 无有效记录。
 */
object RecordChain {

    const val ROLE_NORMAL: String = "normal"
    const val ROLE_REVERSAL: String = "reversal"
    const val ROLE_CORRECTION: String = "correction"

    /** 一条物理记录的链身份视图；[reversalOf] 仅 reversal 行非空，指向被冲销的物理记录 id。 */
    data class Link(
        val id: String,
        val logicalRecordId: String?,
        val role: String?,
        val reversalOf: String?,
    )

    /** 计算一条物理记录的链 hash；[canonicalContent] 由 [CanonicalJson.objectText] 生成。 */
    @JvmStatic
    fun hash(seq: Int, canonicalContent: String, prevHash: String?): String =
        Sha256.hex(seq.toString() + canonicalContent + (prevHash ?: "null"))

    /**
     * 解析每个逻辑单的当前有效物理记录：返回 `logicalRecordId -> 有效物理记录 id`。
     * 仅 normal / correction 参与；被任一 reversal 的 reversalOf 指向的物理记录被排除；
     * 同一逻辑单多条有效候选时后出现者覆盖前者（调用方按 seq 升序传入）。
     */
    @JvmStatic
    fun effectiveIds(links: List<Link>): Map<String, String> {
        val reversed = HashSet<String>()
        for (link in links) {
            if (link.role == ROLE_REVERSAL && link.reversalOf != null) reversed.add(link.reversalOf)
        }
        val out = LinkedHashMap<String, String>()
        for (link in links) {
            if (link.role != ROLE_NORMAL && link.role != ROLE_CORRECTION) continue
            if (link.id in reversed) continue
            val logicalId = link.logicalRecordId ?: continue
            out[logicalId] = link.id
        }
        return out
    }
}
