package io.github.lemnum.finance.common.api

/**
 * 接口契约错误码目录（与 docs/api/README.md §4 一一对应）。
 *
 * 千位段决定 HTTP 状态码大类：0 成功 / 1 → 400 / 2 → 401 / 3 → 403 / 4 → 404 /
 * 5 → 409 / 6 → 429 / 9 → 500（9002/9003 → 502，9004 → 503）。
 * 客户端与服务端统一引用本目录，禁止在业务代码里散落裸数字码。
 */
object ErrorCodes {

    const val OK: Int = 0

    // ----- 1xxx · HTTP 400 · 参数与业务规则 -----
    const val PARAM_INVALID: Int = 1001
    const val AMOUNT_INVALID: Int = 1002
    const val BUSINESS_DATE_INVALID: Int = 1003
    const val TEXT_TOO_LONG: Int = 1004
    const val ENUM_INVALID: Int = 1005
    const val REF_NOT_FOUND: Int = 1006
    const val TRANSFER_ACCOUNTS_INVALID: Int = 1007
    const val OPENING_ADJUSTMENT_INVALID: Int = 1008
    const val LOAN_SPLIT_INVALID: Int = 1009
    const val REFUND_RULE_VIOLATED: Int = 1010
    const val ASSET_RULE_VIOLATED: Int = 1011
    const val CATEGORY_TAG_RULE_VIOLATED: Int = 1012
    const val PLAN_PARAM_INVALID: Int = 1013
    const val BUDGET_PARAM_INVALID: Int = 1014
    const val MEMBER_ROLE_INVITE_INVALID: Int = 1015
    const val ROLE_PERMISSION_INVALID: Int = 1016
    const val USER_INPUT_INVALID: Int = 1017
    const val FILTER_PARAM_INVALID: Int = 1018
    const val IMMUTABLE_FIELD: Int = 1019
    const val REQUIRED_SNAPSHOT_MISSING: Int = 1020
    const val INVITE_CHANNEL_INVALID: Int = 1030
    const val CONFIG_KEY_INVALID: Int = 1031
    const val IMPORT_FILE_INVALID: Int = 1032

    // ----- 2xxx · HTTP 401 · 登录与凭证 -----
    const val UNAUTHENTICATED: Int = 2001
    const val TOKEN_EXPIRED: Int = 2002
    const val TOKEN_REVOKED: Int = 2003
    const val BAD_CREDENTIALS: Int = 2004
    const val SMS_CODE_INVALID: Int = 2005
    const val LOGIN_SESSION_EXPIRED: Int = 2006
    const val CAPTCHA_INVALID: Int = 2007

    // ----- 3xxx · HTTP 403 · 无权限或状态禁止 -----
    const val NO_SYSTEM_PERMISSION: Int = 3001
    const val WECHAT_BOUND_OTHER: Int = 3002
    const val ACCOUNT_NOT_OPEN: Int = 3003
    const val LOGIN_PROVIDER_DISABLED: Int = 3004
    const val ACCOUNT_DISABLED: Int = 3005
    const val NO_LEDGER_PERMISSION: Int = 3006
    const val OWNER_ONLY: Int = 3007
    const val LEDGER_ARCHIVED: Int = 3008
    const val SYSTEM_ROLE_LOCKED: Int = 3009
    const val CANNOT_DISABLE_SELF: Int = 3010
    const val CANNOT_REVOKE_SELF_ADMIN: Int = 3011
    const val LAST_ADMIN_PROTECTED: Int = 3012
    const val CANNOT_REMOVE_OWNER: Int = 3013
    const val INVITE_NOT_ACTIONABLE: Int = 3014
    const val OWNER_CANNOT_LEAVE: Int = 3015

    // ----- 4xxx · HTTP 404 · 不存在（不暴露存在性） -----
    const val LEDGER_NOT_FOUND: Int = 4001
    const val RECORD_NOT_FOUND: Int = 4002
    const val ACCOUNT_NOT_FOUND: Int = 4003
    const val ASSET_NOT_FOUND: Int = 4004
    const val LIABILITY_NOT_FOUND: Int = 4005
    const val CATEGORY_TAG_NOT_FOUND: Int = 4006
    const val PLAN_NOT_FOUND: Int = 4007
    const val MEMBER_OR_INVITE_NOT_FOUND: Int = 4008
    const val USER_NOT_FOUND: Int = 4009
    const val REG_INVITE_NOT_FOUND: Int = 4010
    const val CATEGORY_TEMPLATE_NOT_FOUND: Int = 4011

    // ----- 5xxx · HTTP 409 · 状态冲突 / 并发 -----
    const val CONCURRENT_MODIFIED: Int = 5001
    const val UNIQUE_CONFLICT: Int = 5002
    const val LEDGER_INVITE_EXPIRED: Int = 5003
    const val PENDING_STATE_INVALID: Int = 5004
    const val PLAN_STATE_INVALID: Int = 5005
    const val ACCOUNT_BALANCE_NOT_ZERO: Int = 5006
    const val ACCOUNT_OPENING_EXISTS: Int = 5007
    const val ASSET_STATE_INVALID: Int = 5008
    const val MEMBER_ALREADY_JOINED_OR_REMOVED: Int = 5009
    const val REG_INVITE_EXHAUSTED: Int = 5010
    const val USERNAME_OR_PHONE_TAKEN: Int = 5011

    // ----- 6xxx · HTTP 429 · 频控 -----
    const val SMS_TOO_FREQUENT: Int = 6001
    const val SMS_DAILY_LIMIT: Int = 6002
    const val SMS_IP_LIMIT: Int = 6003
    const val LOGIN_TOO_FREQUENT: Int = 6004
    const val SMS_SITE_LIMIT: Int = 6005
    const val RATE_LIMITED: Int = 6006

    // ----- 9xxx · HTTP 500 / 502 / 503 -----
    const val INTERNAL_ERROR: Int = 9001
    const val WECHAT_UNAVAILABLE: Int = 9002
    const val SMS_UNAVAILABLE: Int = 9003
    const val SERVICE_UNAVAILABLE: Int = 9004

    /** 错误码 → HTTP 状态码大类（与契约 §1 一致）。 */
    @JvmStatic
    fun httpStatus(code: Int): Int = when (code / 1000) {
        0 -> 200
        1 -> 400
        2 -> 401
        3 -> 403
        4 -> 404
        5 -> 409
        6 -> 429
        9 -> when (code) {
            9002, 9003 -> 502
            9004 -> 503
            else -> 500
        }
        else -> 500
    }
}
