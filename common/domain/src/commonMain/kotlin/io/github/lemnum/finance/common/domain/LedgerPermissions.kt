package io.github.lemnum.finance.common.domain

/**
 * 账本权限目录：与种子数据 sys_permission / 接口权限码保持一致。
 * SWITCHABLE 可在角色权限矩阵中开关；OWNER_ONLY 仅创建者（owner）拥有。
 */
object LedgerPermissions {

    /** 可在账本角色权限矩阵中开关的权限点。 */
    @JvmField
    val SWITCHABLE: List<String> = listOf(
        "record.write", "plan.write", "budget.write", "asset.write",
        "liability.write", "tag.write", "category.write", "account.write",
    )

    /** 仅账本创建者持有的权限点。 */
    @JvmField
    val OWNER_ONLY: List<String> = listOf(
        "member.invite", "member.remove", "member.role.write",
        "role.permission.write", "ledger.settings.write",
    )

    /** 全部账本权限点（先开关类，后 owner 专属类）。 */
    @JvmField
    val ALL: List<String> = SWITCHABLE + OWNER_ONLY
}
