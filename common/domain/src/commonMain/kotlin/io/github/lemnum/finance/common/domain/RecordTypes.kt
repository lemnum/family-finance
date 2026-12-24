package io.github.lemnum.finance.common.domain

/**
 * 流水业务类型 / 角色 / 调拨类型 / 特殊标记的跨端枚举常量。
 * 取值与数据库存储、HTTP 契约一致，禁止在业务代码里另写字面量集合。
 */
object RecordTypes {

    const val INCOME: String = "income"
    const val EXPENSE: String = "expense"
    const val REFUND: String = "refund"
    const val TRANSFER: String = "transfer"
    const val OPENING: String = "opening"
    const val ADJUSTMENT: String = "adjustment"

    /** 全部业务类型（对外查询筛选允许的集合）。 */
    @JvmField
    val ALL: List<String> = listOf(INCOME, EXPENSE, REFUND, TRANSFER, OPENING, ADJUSTMENT)

    /** 客户端 `POST /records` 可直接创建的调拨类型；资产相关类型只由资产接口生成。 */
    @JvmField
    val CLIENT_TRANSFER_KINDS: List<String> = listOf("account_account", "external_in")

    const val TRANSFER_ACCOUNT_ACCOUNT: String = "account_account"
    const val TRANSFER_EXTERNAL_IN: String = "external_in"
    const val TRANSFER_ACCOUNT_ASSET: String = "account_asset"
    const val TRANSFER_ASSET_ACCOUNT: String = "asset_account"

    const val OPENING_ACCOUNT: String = "account"
    const val OPENING_LIABILITY: String = "liability"

    /** 特殊标记：资产提取亏损（投资亏损）。 */
    const val SPECIAL_INVESTMENT_LOSS: String = "investment_loss"

    @JvmStatic
    fun isValidBusinessType(type: String?): Boolean = type != null && type in ALL

    @JvmStatic
    fun isClientTransferKind(kind: String?): Boolean = kind != null && kind in CLIENT_TRANSFER_KINDS
}
