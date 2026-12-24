package io.github.lemnum.finance.common.domain

/**
 * 输入长度与数量上限（D16）：超限一律拒绝（错误码 1004），不截断。跨端统一引用，禁止散落魔数。
 */
object Limits {
    const val PERSON_NAME = 32
    const val CATEGORY_NAME = 32
    const val CATEGORY_MAX_DEPTH = 3
    const val TAG_NAME = 24
    const val TAG_PER_RECORD = 10
    const val ACCOUNT_NAME = 32
    const val ACCOUNT_TAIL_DIGITS = 4
    const val ASSET_NAME = 40
    const val ASSET_UNIT_LABEL = 8
    const val REMARK = 200
    const val LEDGER_NAME = 32
    const val LIABILITY_NAME = 32
    const val PLAN_NAME = 32
    const val NICKNAME = 20
    const val USERNAME_MIN = 4
    const val USERNAME_MAX = 20
    const val PASSWORD_MIN = 8
    const val PASSWORD_MAX = 64
    const val MEMBER_REMARK = 20
    const val KEYWORD = 50
    const val SPLIT_GROUP = 32
}

/**
 * 主数据（类别 / 标签 / 账户 / 资产 / 负债）的枚举、状态机与格式校验规则（跨端共享）。
 * 业务错误码由调用方按场景映射（本对象只返回布尔/规范值）。
 */
object MasterRules {

    /** 收支方向：income / expense。 */
    @JvmField
    val DIRECTIONS: List<String> = listOf("income", "expense")

    /** 账户类型。 */
    @JvmField
    val ACCOUNT_TYPES: List<String> = listOf("bank", "credit_card", "cash", "third_party", "other")

    /** 账户状态：active / disabled / deleted（deleted 为终态）。 */
    @JvmField
    val ACCOUNT_STATUSES: List<String> = listOf("active", "disabled", "deleted")

    /** 资产类型。 */
    @JvmField
    val ASSET_TYPES: List<String> = listOf("wealth", "stock", "bond", "property", "other")

    /** 资产状态。 */
    @JvmField
    val ASSET_STATUSES: List<String> = listOf("holding", "matured", "sold", "disposed")

    /** 负债类型。 */
    @JvmField
    val LIABILITY_TYPES: List<String> = listOf("mortgage", "car_loan", "credit_loan", "other")

    /** 负债创建方式。 */
    @JvmField
    val LIABILITY_MODES: List<String> = listOf("opening", "borrow")

    /** 标签 / 类别状态（启用 / 停用）。 */
    @JvmField
    val ENABLE_STATUSES: List<String> = listOf("active", "disabled")

    /** V1 仅支持人民币。 */
    const val CURRENCY_CNY: String = "CNY"

    @JvmStatic
    fun isValidDirection(direction: String?): Boolean = direction != null && direction in DIRECTIONS

    @JvmStatic
    fun isValidAccountType(type: String?): Boolean = type != null && type in ACCOUNT_TYPES

    @JvmStatic
    fun isValidAssetType(type: String?): Boolean = type != null && type in ASSET_TYPES

    @JvmStatic
    fun isValidLiabilityType(type: String?): Boolean = type != null && type in LIABILITY_TYPES

    @JvmStatic
    fun isValidLiabilityMode(mode: String?): Boolean = mode != null && mode in LIABILITY_MODES

    /** 尾号：null 合法（可不填）；非 null 须为 4 位数字。 */
    @JvmStatic
    fun isValidTailNo(tailNo: String?): Boolean = tailNo == null || Regex("^\\d{4}$").matches(tailNo)

    /**
     * 资产状态机：`holding → matured | disposed`；`matured → disposed | sold`；
     * `sold` / `disposed` 为终态。相同状态视为无需变更（返回 false，由调用方忽略）。
     */
    @JvmStatic
    fun canTransitionAsset(from: String?, to: String?): Boolean = when (from) {
        "holding" -> to == "matured" || to == "disposed"
        "matured" -> to == "disposed" || to == "sold"
        else -> false
    }

    /** 资产是否已清仓（剩余笔数扣减本次后为 0）。 */
    @JvmStatic
    fun clearsAsset(remainingUnits: Long, units: Long): Boolean = remainingUnits - units == 0L
}
