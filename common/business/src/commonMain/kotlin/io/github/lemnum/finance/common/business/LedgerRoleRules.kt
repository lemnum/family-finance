package io.github.lemnum.finance.common.business

/**
 * 账本成员角色规则（角色码只有 `maintainer` 维护者 / `auditor` 审计者；
 * 「创建者」由 `ledger.owner_member_id` 派生，不落角色列）。
 */
object LedgerRoleRules {

    const val MAINTAINER: String = "maintainer"
    const val AUDITOR: String = "auditor"

    @JvmField
    val ROLE_CODES: List<String> = listOf(MAINTAINER, AUDITOR)

    @JvmStatic
    fun isMaintainer(roleCode: String?): Boolean = MAINTAINER == roleCode

    @JvmStatic
    fun isAuditor(roleCode: String?): Boolean = AUDITOR == roleCode

    /** 界面角色文案：创建者 / 审计者 / 维护者。 */
    @JvmStatic
    fun roleText(isOwner: Boolean, roleCode: String?): String = when {
        isOwner -> "创建者"
        isAuditor(roleCode) -> "审计者"
        else -> "维护者"
    }

    /** 权限矩阵能否为 `roleCode` 写入该 `allow` 值：审计者不可被授予任何可开关写权限。 */
    @JvmStatic
    fun canGrantPermission(roleCode: String?, allow: Boolean): Boolean = !(allow && isAuditor(roleCode))
}
