package io.github.lemnum.finance.common.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ApiContractTest {

    @Test
    fun errorCodeHttpStatusMapping() {
        assertEquals(200, ErrorCodes.httpStatus(ErrorCodes.OK))
        assertEquals(400, ErrorCodes.httpStatus(ErrorCodes.PARAM_INVALID))
        assertEquals(401, ErrorCodes.httpStatus(ErrorCodes.TOKEN_EXPIRED))
        assertEquals(403, ErrorCodes.httpStatus(ErrorCodes.OWNER_ONLY))
        assertEquals(404, ErrorCodes.httpStatus(ErrorCodes.PLAN_NOT_FOUND))
        assertEquals(409, ErrorCodes.httpStatus(ErrorCodes.CONCURRENT_MODIFIED))
        assertEquals(429, ErrorCodes.httpStatus(ErrorCodes.SMS_TOO_FREQUENT))
        assertEquals(500, ErrorCodes.httpStatus(ErrorCodes.INTERNAL_ERROR))
        assertEquals(502, ErrorCodes.httpStatus(ErrorCodes.WECHAT_UNAVAILABLE))
        assertEquals(502, ErrorCodes.httpStatus(ErrorCodes.SMS_UNAVAILABLE))
        assertEquals(503, ErrorCodes.httpStatus(ErrorCodes.SERVICE_UNAVAILABLE))
    }

    @Test
    fun envelopeAndPageResult() {
        val env = ApiEnvelope.ok("data")
        assertEquals(0, env.code)
        assertEquals("ok", env.message)
        assertEquals("data", env.data)
        assertEquals(0, ApiEnvelope.ok<String?>(null).code)

        val page = PageResult.of(listOf("a", "b"), total = 5, page = 1, size = 2)
        assertTrue(page.hasMore)
        assertEquals(listOf("a", "b"), page.items)
        assertFalse(PageResult.of(listOf("a"), total = 2, page = 2, size = 2).hasMore)
        assertFalse(PageResult.of(emptyList<String>(), total = 0, page = 1, size = 20).hasMore)
    }
}
