package io.github.lemnum.finance.common.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 错误码目录与响应壳的补充契约测试。 */
class ApiContractExtraTest {

    @Test
    fun httpStatusMapsByThousandSegment() {
        assertEquals(200, ErrorCodes.httpStatus(ErrorCodes.OK))
        for (code in listOf(1000, 1001, 1020, 1030, 1031, 1999)) assertEquals(400, ErrorCodes.httpStatus(code))
        for (code in listOf(2000, 2001, 2007)) assertEquals(401, ErrorCodes.httpStatus(code))
        for (code in listOf(3000, 3001, 3015)) assertEquals(403, ErrorCodes.httpStatus(code))
        for (code in listOf(4000, 4001, 4011)) assertEquals(404, ErrorCodes.httpStatus(code))
        for (code in listOf(5000, 5001, 5011)) assertEquals(409, ErrorCodes.httpStatus(code))
        for (code in listOf(6000, 6001, 6006)) assertEquals(429, ErrorCodes.httpStatus(code))
        for (code in listOf(9000, 9001, 9999)) assertEquals(500, ErrorCodes.httpStatus(code))
        assertEquals(502, ErrorCodes.httpStatus(9002))
        assertEquals(502, ErrorCodes.httpStatus(9003))
        assertEquals(503, ErrorCodes.httpStatus(9004))
        assertEquals(500, ErrorCodes.httpStatus(7000)) // 未知千位段兜底
        assertEquals(500, ErrorCodes.httpStatus(-1001))
    }

    @Test
    fun errorCodeConstantsMatchContractNumbers() {
        assertEquals(0, ErrorCodes.OK)
        assertEquals(1001, ErrorCodes.PARAM_INVALID)
        assertEquals(1002, ErrorCodes.AMOUNT_INVALID)
        assertEquals(1003, ErrorCodes.BUSINESS_DATE_INVALID)
        assertEquals(1004, ErrorCodes.TEXT_TOO_LONG)
        assertEquals(1005, ErrorCodes.ENUM_INVALID)
        assertEquals(1006, ErrorCodes.REF_NOT_FOUND)
        assertEquals(1007, ErrorCodes.TRANSFER_ACCOUNTS_INVALID)
        assertEquals(1008, ErrorCodes.OPENING_ADJUSTMENT_INVALID)
        assertEquals(1009, ErrorCodes.LOAN_SPLIT_INVALID)
        assertEquals(1010, ErrorCodes.REFUND_RULE_VIOLATED)
        assertEquals(1011, ErrorCodes.ASSET_RULE_VIOLATED)
        assertEquals(1012, ErrorCodes.CATEGORY_TAG_RULE_VIOLATED)
        assertEquals(1013, ErrorCodes.PLAN_PARAM_INVALID)
        assertEquals(1014, ErrorCodes.BUDGET_PARAM_INVALID)
        assertEquals(1015, ErrorCodes.MEMBER_ROLE_INVITE_INVALID)
        assertEquals(1016, ErrorCodes.ROLE_PERMISSION_INVALID)
        assertEquals(1017, ErrorCodes.USER_INPUT_INVALID)
        assertEquals(1018, ErrorCodes.FILTER_PARAM_INVALID)
        assertEquals(1019, ErrorCodes.IMMUTABLE_FIELD)
        assertEquals(1020, ErrorCodes.REQUIRED_SNAPSHOT_MISSING)
        assertEquals(1030, ErrorCodes.INVITE_CHANNEL_INVALID)
        assertEquals(1031, ErrorCodes.CONFIG_KEY_INVALID)

        assertEquals(2001, ErrorCodes.UNAUTHENTICATED)
        assertEquals(2002, ErrorCodes.TOKEN_EXPIRED)
        assertEquals(2003, ErrorCodes.TOKEN_REVOKED)
        assertEquals(2004, ErrorCodes.BAD_CREDENTIALS)
        assertEquals(2005, ErrorCodes.SMS_CODE_INVALID)
        assertEquals(2006, ErrorCodes.LOGIN_SESSION_EXPIRED)
        assertEquals(2007, ErrorCodes.CAPTCHA_INVALID)

        assertEquals(3001, ErrorCodes.NO_SYSTEM_PERMISSION)
        assertEquals(3002, ErrorCodes.WECHAT_BOUND_OTHER)
        assertEquals(3003, ErrorCodes.ACCOUNT_NOT_OPEN)
        assertEquals(3004, ErrorCodes.LOGIN_PROVIDER_DISABLED)
        assertEquals(3005, ErrorCodes.ACCOUNT_DISABLED)
        assertEquals(3006, ErrorCodes.NO_LEDGER_PERMISSION)
        assertEquals(3007, ErrorCodes.OWNER_ONLY)
        assertEquals(3008, ErrorCodes.LEDGER_ARCHIVED)
        assertEquals(3009, ErrorCodes.SYSTEM_ROLE_LOCKED)
        assertEquals(3010, ErrorCodes.CANNOT_DISABLE_SELF)
        assertEquals(3011, ErrorCodes.CANNOT_REVOKE_SELF_ADMIN)
        assertEquals(3012, ErrorCodes.LAST_ADMIN_PROTECTED)
        assertEquals(3013, ErrorCodes.CANNOT_REMOVE_OWNER)
        assertEquals(3014, ErrorCodes.INVITE_NOT_ACTIONABLE)
        assertEquals(3015, ErrorCodes.OWNER_CANNOT_LEAVE)

        assertEquals(4001, ErrorCodes.LEDGER_NOT_FOUND)
        assertEquals(4002, ErrorCodes.RECORD_NOT_FOUND)
        assertEquals(4003, ErrorCodes.ACCOUNT_NOT_FOUND)
        assertEquals(4004, ErrorCodes.ASSET_NOT_FOUND)
        assertEquals(4005, ErrorCodes.LIABILITY_NOT_FOUND)
        assertEquals(4006, ErrorCodes.CATEGORY_TAG_NOT_FOUND)
        assertEquals(4007, ErrorCodes.PLAN_NOT_FOUND)
        assertEquals(4008, ErrorCodes.MEMBER_OR_INVITE_NOT_FOUND)
        assertEquals(4009, ErrorCodes.USER_NOT_FOUND)
        assertEquals(4010, ErrorCodes.REG_INVITE_NOT_FOUND)
        assertEquals(4011, ErrorCodes.CATEGORY_TEMPLATE_NOT_FOUND)

        assertEquals(5001, ErrorCodes.CONCURRENT_MODIFIED)
        assertEquals(5002, ErrorCodes.UNIQUE_CONFLICT)
        assertEquals(5003, ErrorCodes.LEDGER_INVITE_EXPIRED)
        assertEquals(5004, ErrorCodes.PENDING_STATE_INVALID)
        assertEquals(5005, ErrorCodes.PLAN_STATE_INVALID)
        assertEquals(5006, ErrorCodes.ACCOUNT_BALANCE_NOT_ZERO)
        assertEquals(5007, ErrorCodes.ACCOUNT_OPENING_EXISTS)
        assertEquals(5008, ErrorCodes.ASSET_STATE_INVALID)
        assertEquals(5009, ErrorCodes.MEMBER_ALREADY_JOINED_OR_REMOVED)
        assertEquals(5010, ErrorCodes.REG_INVITE_EXHAUSTED)
        assertEquals(5011, ErrorCodes.USERNAME_OR_PHONE_TAKEN)

        assertEquals(6001, ErrorCodes.SMS_TOO_FREQUENT)
        assertEquals(6002, ErrorCodes.SMS_DAILY_LIMIT)
        assertEquals(6003, ErrorCodes.SMS_IP_LIMIT)
        assertEquals(6004, ErrorCodes.LOGIN_TOO_FREQUENT)
        assertEquals(6005, ErrorCodes.SMS_SITE_LIMIT)
        assertEquals(6006, ErrorCodes.RATE_LIMITED)

        assertEquals(9001, ErrorCodes.INTERNAL_ERROR)
        assertEquals(9002, ErrorCodes.WECHAT_UNAVAILABLE)
        assertEquals(9003, ErrorCodes.SMS_UNAVAILABLE)
        assertEquals(9004, ErrorCodes.SERVICE_UNAVAILABLE)
    }

    @Test
    fun pageResultHasMoreBoundaries() {
        assertTrue(PageResult.of(listOf("a"), total = 21, page = 1, size = 20).hasMore)
        assertFalse(PageResult.of(listOf("a"), total = 20, page = 1, size = 20).hasMore)
        assertTrue(PageResult.of(listOf("a"), total = 40, page = 1, size = 20).hasMore)
        assertFalse(PageResult.of(emptyList<String>(), total = 40, page = 2, size = 20).hasMore)
        val page = PageResult.of(listOf("a"), total = 1, page = 1, size = 20)
        assertEquals(1, page.total)
        assertEquals(1, page.page)
        assertEquals(20, page.size)
        assertEquals(0, ApiEnvelope.ok("x").code)
    }

    @Test
    fun envelopeOkPassesMessageAndPayload() {
        val env = ApiEnvelope.ok(123)
        assertEquals(0, env.code)
        assertEquals("ok", env.message)
        assertEquals(123, env.data)
    }
}
