package io.github.lemnum.finance.common.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DomainKernelTest {

    @Test
    fun businessDateParsesOnlyRealCalendarDates() {
        val d = BusinessDate.parse("2024-02-29")
        assertEquals(2024, d?.year)
        assertEquals(2, d?.month)
        assertEquals(29, d?.day)
        assertEquals("2024-02-29", d.toString())

        assertNull(BusinessDate.parse("2023-02-29"))
        assertNull(BusinessDate.parse("2024-13-01"))
        assertNull(BusinessDate.parse("2024-00-10"))
        assertNull(BusinessDate.parse("2024-1-1"))
        assertNull(BusinessDate.parse("2024/02/01"))
        assertNull(BusinessDate.parse(null))
    }

    @Test
    fun businessDateEpochDayMatchesKnownAnchors() {
        assertEquals(0L, BusinessDate.parse("1970-01-01")!!.epochDay)
        assertEquals(10957L, BusinessDate.parse("2000-01-01")!!.epochDay)
        assertEquals(-719162L, BusinessDate.parse("0001-01-01")!!.epochDay)
        assertEquals(2932896L, BusinessDate.parse("9999-12-31")!!.epochDay)
        for (text in listOf("1970-01-01", "2000-02-29", "2024-02-29", "2026-12-25", "0001-01-01", "9999-12-31")) {
            val d = BusinessDate.parse(text)!!
            assertEquals(text, BusinessDate.ofEpochDay(d.epochDay).toString())
        }
    }

    @Test
    fun businessDatePlusDaysCrossesLeapAndYearBoundary() {
        assertEquals("2024-02-29", BusinessDate.parse("2024-02-28")!!.plusDays(1).toString())
        assertEquals("2024-03-01", BusinessDate.parse("2024-02-29")!!.plusDays(1).toString())
        assertEquals("2025-01-01", BusinessDate.parse("2024-12-31")!!.plusDays(1).toString())
        assertEquals("2023-12-31", BusinessDate.parse("2024-01-01")!!.plusDays(-1).toString())
    }

    @Test
    fun businessDatePlusMonthsClampsToMonthEnd() {
        assertEquals("2024-02-29", BusinessDate.parse("2024-01-31")!!.plusMonths(1).toString())
        assertEquals("2025-02-28", BusinessDate.parse("2025-01-31")!!.plusMonths(1).toString())
        assertEquals("2024-02-29", BusinessDate.parse("2024-03-31")!!.plusMonths(-1).toString())
        assertEquals("2025-03-15", BusinessDate.parse("2024-03-15")!!.plusMonths(12).toString())
        assertEquals("2024-05-31", BusinessDate.parse("2024-01-31")!!.plusMonths(4).toString())
    }

    @Test
    fun businessDateFromEpochMillisUsesOffset() {
        // 2026-12-25T00:00:00+08:00 == 2026-12-24T16:00:00Z
        val millis = 1798128000000L
        assertEquals("2026-12-25", BusinessDate.fromEpochMillis(millis, 8 * 3600).toString())
        assertEquals("2026-12-24", BusinessDate.fromEpochMillis(millis, 0).toString())
    }

    @Test
    fun businessDateComparison() {
        val a = BusinessDate.parse("2026-12-25")!!
        val b = BusinessDate.parse("2026-12-26")!!
        assertTrue(a.isBefore(b))
        assertFalse(a.isAfter(b))
        assertTrue(a.compareTo(b) < 0)
        assertEquals(a, BusinessDate.parse("2026-12-25"))
    }

    @Test
    fun moneyHalfUpRoundingAndArithmetic() {
        assertEquals(3333L, Money.roundHalfUpDiv(10000, 3))
        assertEquals(1L, Money.roundHalfUpDiv(1, 2))
        assertEquals(0L, Money.roundHalfUpDiv(1, 3))
        val m = Money.of(10000).multiply(1).divideHalfUp(3)
        assertEquals(3333L, m.cents)
        assertEquals(10001L, (Money.of(10000) + Money.of(1)).cents)
        assertEquals(-500L, Money.of(500).unaryMinus().cents)
        assertTrue(Money.of(1).isPositive())
        assertTrue(Money.zero().isZero())
    }

    @Test
    fun ulidGeneratesDeterministic26CharCode() {
        val random = ByteArray(10)
        val id = Ulid.generate(0L, random)
        assertEquals(26, id.length)
        assertEquals("0".repeat(26), id)
        // 时间戳 1 毫秒 -> 末位时间字符为 1
        val one = Ulid.generate(1L, random)
        assertEquals("0000000001" + "0".repeat(16), one)
        // 随机数全 0xff -> 16 个 Z
        val allOnes = Ulid.generate(0L, ByteArray(10) { 0xff.toByte() })
        assertEquals("0".repeat(10) + "Z".repeat(16), allOnes)
        // 字符集只含 Crockford Base32
        val sample = Ulid.generate(1798128000000L, byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10))
        assertTrue(sample.all { it in "0123456789ABCDEFGHJKMNPQRSTVWXYZ" })
        // 同时间戳下按随机字节递增，ULID 字典序单调
        val a = Ulid.generate(100L, ByteArray(10) { 1 })
        val b = Ulid.generate(100L, ByteArray(10) { 2 })
        assertTrue(a < b)
    }

    @Test
    fun canonicalJsonQuotesAndSerializesInColumnOrder() {
        assertEquals("null", CanonicalJson.quote(null))
        assertEquals("\"a\\\"b\\\\c\"", CanonicalJson.quote("a\"b\\c"))
        assertEquals("\"\\b\\f\\n\\r\\t\"", CanonicalJson.quote("\b\u000C\n\r\t"))
        assertEquals("\"\\u0001\"", CanonicalJson.quote("\u0001"))

        val columns = arrayOf("id", "amount", "memo", "flag", "none")
        val values = arrayOf<Any?>("r1", 123L, "he said \"hi\"", true, null)
        assertEquals(
            "{\"id\":\"r1\",\"amount\":123,\"memo\":\"he said \\\"hi\\\"\",\"flag\":true,\"none\":null}",
            CanonicalJson.objectText(columns, values),
        )
    }

    @Test
    fun planPeriodCodesAndMonths() {
        assertEquals(PlanPeriod.MONTH, PlanPeriod.fromCode("month"))
        assertEquals(3, PlanPeriod.QUARTER.months)
        assertEquals(12, PlanPeriod.YEAR.months)
        assertNull(PlanPeriod.fromCode("week"))
        assertNull(PlanPeriod.fromCode(null))
    }

    @Test
    fun ledgerPermissionCatalog() {
        assertEquals(8, LedgerPermissions.SWITCHABLE.size)
        assertEquals(5, LedgerPermissions.OWNER_ONLY.size)
        assertEquals(13, LedgerPermissions.ALL.size)
        assertTrue(LedgerPermissions.OWNER_ONLY.contains("ledger.settings.write"))
        assertFalse(LedgerPermissions.SWITCHABLE.contains("ledger.settings.write"))
    }
}
