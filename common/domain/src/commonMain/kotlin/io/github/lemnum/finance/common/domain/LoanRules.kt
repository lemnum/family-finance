package io.github.lemnum.finance.common.domain

/**
 * 还本付息归一化规则（负债还款 / 计划待办）：
 * - `principal` 与 `interest` 皆空 → 不记负债（返回 null，合法，由调用方按场景处理）；
 * - 只填一项 → 按 `amount - 已填项` 补齐另一项；
 * - 两项皆填 → 必须 `principal + interest == amount`；
 * - 任一为负或不满足等式 → 返回 null（调用方按场景抛 1009「本息之和须等于金额」）。
 */
object LoanRules {

    data class Split(val principal: Long, val interest: Long)

    /** 至少一项非空时做归一化；非法返回 null。两项皆空返回 null（调用方需先区分）。 */
    @JvmStatic
    fun split(amount: Long, principal: Long?, interest: Long?): Split? {
        if (principal == null && interest == null) return null
        var p = principal
        var i = interest
        if (p != null && i == null) {
            i = amount - p
        } else if (p == null && i != null) {
            p = amount - i
        }
        val pp = p ?: return null
        val ii = i ?: return null
        if (pp < 0 || ii < 0 || pp + ii != amount) return null
        return Split(pp, ii)
    }

    /** 两项都为空或之和等于 amount 视为满足（预设场景只校验同时给出时的和）。 */
    @JvmStatic
    fun sumMatches(amount: Long, principal: Long?, interest: Long?): Boolean =
        principal == null || interest == null || principal + interest == amount
}
