package io.github.lemnum.finance.common.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 共享领域内核的边界与异常分支补充测试（与 DomainKernelTest / DomainRulesTest 互补）。 */
class DomainEdgeCasesTest {

    // ---------------- BusinessDate ----------------

    @Test
    fun businessDateRejectsOutOfRangeAndInvalidInput() {
        assertNull(BusinessDate.of(0, 1, 1))
        assertNull(BusinessDate.of(10000, 1, 1))
        assertNull(BusinessDate.of(2026, 13, 1))
        assertNull(BusinessDate.of(2026, 0, 1))
        assertNull(BusinessDate.of(2026, 4, 31))
        assertNull(BusinessDate.of(2026, 2, 29))
        assertNull(BusinessDate.of(1900, 2, 29)) // 百年不闰
        assertNotNull(BusinessDate.of(2000, 2, 29)) // 四百年再闰
        assertNull(BusinessDate.parse("2026-2-01"))
        assertNull(BusinessDate.parse("2026-02-1"))
        assertNull(BusinessDate.parse("2026-02-0a"))
        assertNull(BusinessDate.parse("2026-02-29"))
        assertNull(BusinessDate.parse(" 2026-02-01"))
        assertEquals("0001-01-01", BusinessDate.of(1, 1, 1).toString())
        assertEquals("9999-12-31", BusinessDate.of(9999, 12, 31).toString())
    }

    @Test
    fun businessDateMonthArithmeticAcrossYearAndClamping() {
        val dec31 = assertNotNull(BusinessDate.parse("2025-12-31"))
        assertEquals("2026-01-31", dec31.plusMonths(1).toString())
        assertEquals("2024-12-31", dec31.plusMonths(-12).toString())
        assertEquals("2024-12-31", assertNotNull(BusinessDate.parse("2025-01-31")).plusMonths(-1).toString())
        assertEquals("2025-02-28", assertNotNull(BusinessDate.parse("2024-02-29")).plusMonths(12).toString())
        assertEquals("2024-05-31", assertNotNull(BusinessDate.parse("2024-01-31")).plusMonths(4).toString())
        assertEquals("2023-03-31", assertNotNull(BusinessDate.parse("2024-03-31")).plusMonths(-12).toString())
    }

    @Test
    fun businessDateEpochConversionAndComparison() {
        val d = assertNotNull(BusinessDate.parse("2026-12-25"))
        assertEquals(d, BusinessDate.ofEpochDay(d.epochDay))
        assertEquals(d.hashCode(), assertNotNull(BusinessDate.parse("2026-12-25")).hashCode())
        assertNotEquals(d, BusinessDate.parse("2026-12-24"))
        assertEquals(0, d.compareTo(assertNotNull(BusinessDate.parse("2026-12-25"))))
        assertTrue(assertNotNull(BusinessDate.parse("2026-12-26")).isAfter(d))
        assertFalse(assertNotNull(BusinessDate.parse("2026-12-25")).isAfter(d))
        assertFalse(d.isBefore(assertNotNull(BusinessDate.parse("2026-12-25"))))

        // 负 epoch 毫秒跨越 1970 边界，时区偏移按秒
        assertEquals("1969-12-31", BusinessDate.fromEpochMillis(-1L, 0).toString())
        assertEquals("1970-01-01", BusinessDate.fromEpochMillis(-1L, 1).toString())
        assertEquals("1969-12-31", BusinessDate.fromEpochMillis(-1000L, 0).toString())

        assertFailsWith<IllegalArgumentException> { BusinessDate.ofEpochDay(3_000_000L) }
        assertFailsWith<IllegalArgumentException> { BusinessDate.ofEpochDay(-800_000L) }
    }

    // ---------------- Money ----------------

    @Test
    fun moneyArithmeticAndComparison() {
        val a = Money.of(1000)
        val b = Money.of(300)
        assertEquals(700L, (a - b).cents)
        assertEquals(1300L, (a + b).cents)
        assertEquals(3000L, a.multiply(3).cents)
        assertTrue(b.isPositive())
        assertFalse(b.isNegative())
        assertTrue(Money.of(-1).isNegative())
        assertTrue(Money.zero().isZero())
        assertTrue(b < a)
        assertEquals(a, Money.of(1000))
        assertEquals(a.hashCode(), Money.of(1000).hashCode())
        assertEquals("Money(1000)", a.toString())
        assertEquals(333L, Money.of(1000).divideHalfUp(3).cents)
        assertEquals(999L, Money.of(999).divideHalfUp(1).cents)

        // HALF_UP 边界：0.5 分进位、0.49 分舍弃
        assertEquals(2L, Money.roundHalfUpDiv(3, 2))
        assertEquals(1L, Money.roundHalfUpDiv(1, 2))
        assertEquals(0L, Money.roundHalfUpDiv(49, 100))
        assertEquals(1L, Money.roundHalfUpDiv(50, 100))
    }

    // ---------------- Ulid ----------------

    @Test
    fun ulidValidatesInputsAndEncodesCrockfordAlphabet() {
        assertFailsWith<IllegalArgumentException> { Ulid.generate(-1L, ByteArray(10)) }
        assertFailsWith<IllegalArgumentException> { Ulid.generate(0L, ByteArray(9)) }
        assertFailsWith<IllegalArgumentException> { Ulid.generate(0L, ByteArray(11)) }
        val alphabet = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        val id = Ulid.generate(1798128000000L, ByteArray(10) { (it * 13 + 7).toByte() })
        assertEquals(26, id.length)
        assertTrue(id.all { it in alphabet })
        val a = Ulid.generate(1_000L, ByteArray(10) { 1 })
        val b = Ulid.generate(1_001L, ByteArray(10) { 1 })
        assertTrue(a < b)
    }

    // ---------------- CanonicalJson ----------------

    @Test
    fun canonicalJsonEscapesControlsAndPreservesUnicode() {
        assertEquals("\"中文\"", CanonicalJson.quote("中文"))
        assertEquals("\"\\u0000\"", CanonicalJson.quote("\u0000"))
        assertEquals("\"\\u001f\"", CanonicalJson.quote("\u001f"))
        assertEquals("\"/\"", CanonicalJson.quote("/")) // 不转义斜杠
        assertEquals("\"\"", CanonicalJson.quote(""))
        val columns = arrayOf("n", "b", "s", "z", "u")
        val values = arrayOf<Any?>(0, false, "x", null, -5L)
        assertEquals("{\"n\":0,\"b\":false,\"s\":\"x\",\"z\":null,\"u\":-5}", CanonicalJson.objectText(columns, values))
        assertEquals("{}", CanonicalJson.objectText(emptyArray(), emptyArray()))
        assertFailsWith<IllegalArgumentException> { CanonicalJson.objectText(arrayOf("a"), emptyArray()) }
    }

    // ---------------- RecordTypes / RecordChain ----------------

    @Test
    fun recordTypesExposeContractValues() {
        assertEquals(listOf("income", "expense", "refund", "transfer", "opening", "adjustment"), RecordTypes.ALL)
        assertTrue(RecordTypes.isValidBusinessType("income"))
        assertFalse(RecordTypes.isValidBusinessType(null))
        assertFalse(RecordTypes.isValidBusinessType("EXPENSE"))
        assertFalse(RecordTypes.isValidBusinessType("unknown"))
        assertTrue(RecordTypes.isClientTransferKind("account_account"))
        assertTrue(RecordTypes.isClientTransferKind("external_in"))
        assertFalse(RecordTypes.isClientTransferKind("account_asset"))
        assertFalse(RecordTypes.isClientTransferKind(null))
        assertEquals("investment_loss", RecordTypes.SPECIAL_INVESTMENT_LOSS)
    }

    @Test
    fun recordChainEffectiveIdsEdgeCases() {
        assertEquals(Sha256.hex("2{}null"), RecordChain.hash(2, "{}", null))
        val links = listOf(
            RecordChain.Link("a1", "L1", RecordChain.ROLE_NORMAL, null),
            RecordChain.Link("x1", "L9", "unknown", null), // 未知角色忽略
            RecordChain.Link("x2", null, RecordChain.ROLE_NORMAL, null), // 无逻辑单号忽略
            RecordChain.Link("r1", "L1", RecordChain.ROLE_REVERSAL, "  a1"), // 不匹配（带空格）
            RecordChain.Link("r2", "L2", RecordChain.ROLE_REVERSAL, "b1"),
            RecordChain.Link("b1", "L2", RecordChain.ROLE_NORMAL, null),
            RecordChain.Link("b2", "L2", RecordChain.ROLE_NORMAL, null),
            RecordChain.Link("c1", "L3", RecordChain.ROLE_CORRECTION, null),
            RecordChain.Link("c2", "L3", RecordChain.ROLE_NORMAL, null),
        )
        assertEquals(mapOf("L1" to "a1", "L2" to "b2", "L3" to "c2"), RecordChain.effectiveIds(links))
        assertTrue(RecordChain.effectiveIds(emptyList()).isEmpty())
    }

    // ---------------- PlanCycle / PlanPeriod / statuses ----------------

    @Test
    fun planCycleAdvanceTextRejectsBadDatesAndResumeShiftIsMonotonic() {
        assertFailsWith<IllegalArgumentException> { PlanCycle.advanceText(PlanPeriod.MONTH, "2026-02-30", 1) }
        assertFailsWith<IllegalArgumentException> { PlanCycle.advanceText(PlanPeriod.MONTH, "bad", 1) }
        val anchor = assertNotNull(BusinessDate.parse("2026-12-25"))
        assertEquals(0, PlanCycle.resumeShift(PlanPeriod.MONTH, anchor, anchor))
        assertEquals(0, PlanCycle.resumeShift(PlanPeriod.YEAR, assertNotNull(BusinessDate.parse("2027-01-01")), anchor))
        // 按季：锚点 2026-11-01 被冻结，今天 2027-02-15 -> +2 季（2027-05-01）
        assertEquals(
            2,
            PlanCycle.resumeShift(
                PlanPeriod.QUARTER,
                assertNotNull(BusinessDate.parse("2026-11-01")),
                assertNotNull(BusinessDate.parse("2027-02-15")),
            ),
        )
        assertEquals(PlanStatus.ACTIVE, PlanStatus.fromCode("active"))
        assertEquals(PlanStatus.ENDED, PlanStatus.fromCode("ended"))
        assertNull(PlanStatus.fromCode(null))
        assertEquals(PendingStatus.PENDING, PendingStatus.fromCode("pending"))
        assertEquals(PendingStatus.FROZEN, PendingStatus.fromCode("frozen"))
        assertEquals(PendingStatus.CONFIRMED, PendingStatus.fromCode("confirmed"))
        assertEquals(PendingStatus.SKIPPED, PendingStatus.fromCode("skipped"))
        assertNull(PendingStatus.fromCode("pending "))
        assertTrue(PlanCycle.CLEARABLE_PRESET_FIELDS.contains("category_id"))
        assertFalse(PlanCycle.CLEARABLE_PRESET_FIELDS.contains("amount"))
    }

    // ---------------- BudgetPeriod ----------------

    @Test
    fun budgetPeriodStrictFormats() {
        assertFalse(BudgetPeriod.isValid("month", "2026-1"))
        assertFalse(BudgetPeriod.isValid("month", "2026-12-01"))
        assertFalse(BudgetPeriod.isValid("month", "26-12"))
        assertFalse(BudgetPeriod.isValid("month", "abcd-12"))
        assertTrue(BudgetPeriod.isValid("year", "2026"))
        assertFalse(BudgetPeriod.isValid("year", "20261"))
        assertFalse(BudgetPeriod.isValid("year", "abcd"))
        assertFalse(BudgetPeriod.isValid(null, "2026"))
        assertFalse(BudgetPeriod.isValid("year", null))
        assertFalse(BudgetPeriod.isValidKey("year", null))
        assertFalse(BudgetPeriod.isValidType("week"))
        assertTrue(BudgetPeriod.isValidType("month"))
        assertEquals(listOf("month", "year"), BudgetPeriod.TYPES)
    }

    // ---------------- MasterRules / Limits ----------------

    @Test
    fun masterRulesCoversAllEnumsAndTransitions() {
        for (d in listOf("income", "expense")) assertTrue(MasterRules.isValidDirection(d))
        assertFalse(MasterRules.isValidDirection(null))
        assertFalse(MasterRules.isValidDirection("transfer"))

        for (t in listOf("bank", "credit_card", "cash", "third_party", "other")) assertTrue(MasterRules.isValidAccountType(t))
        assertFalse(MasterRules.isValidAccountType(null))
        for (t in listOf("wealth", "stock", "bond", "property", "other")) assertTrue(MasterRules.isValidAssetType(t))
        for (t in listOf("mortgage", "car_loan", "credit_loan", "other")) assertTrue(MasterRules.isValidLiabilityType(t))
        for (m in listOf("opening", "borrow")) assertTrue(MasterRules.isValidLiabilityMode(m))
        assertFalse(MasterRules.isValidLiabilityMode(null))
        assertEquals(listOf("active", "disabled", "deleted"), MasterRules.ACCOUNT_STATUSES)
        assertEquals(listOf("holding", "matured", "sold", "disposed"), MasterRules.ASSET_STATUSES)
        assertEquals(listOf("active", "disabled"), MasterRules.ENABLE_STATUSES)
        assertEquals("CNY", MasterRules.CURRENCY_CNY)

        assertTrue(MasterRules.isValidTailNo(null))
        assertTrue(MasterRules.isValidTailNo("0000"))
        assertTrue(MasterRules.isValidTailNo("9999"))
        assertFalse(MasterRules.isValidTailNo(" 1234"))
        assertFalse(MasterRules.isValidTailNo("12345"))
        assertFalse(MasterRules.isValidTailNo("1234 "))

        assertFalse(MasterRules.canTransitionAsset(null, "holding"))
        assertFalse(MasterRules.canTransitionAsset("holding", "holding"))
        assertFalse(MasterRules.canTransitionAsset("holding", "sold"))
        assertTrue(MasterRules.canTransitionAsset("holding", "matured"))
        assertTrue(MasterRules.canTransitionAsset("holding", "disposed"))
        assertTrue(MasterRules.canTransitionAsset("matured", "sold"))
        assertTrue(MasterRules.canTransitionAsset("matured", "disposed"))
        assertFalse(MasterRules.canTransitionAsset("matured", "holding"))
        assertFalse(MasterRules.canTransitionAsset("matured", null))
        assertFalse(MasterRules.canTransitionAsset("sold", "disposed"))
        assertFalse(MasterRules.canTransitionAsset("disposed", "sold"))
        assertFalse(MasterRules.canTransitionAsset("unknown", "matured"))

        assertTrue(MasterRules.clearsAsset(10, 10))
        assertFalse(MasterRules.clearsAsset(10, 9))
        assertFalse(MasterRules.clearsAsset(0, 1))

        listOf(
            Limits.PERSON_NAME to 32, Limits.CATEGORY_NAME to 32, Limits.TAG_NAME to 24,
            Limits.ACCOUNT_NAME to 32, Limits.ASSET_NAME to 40, Limits.REMARK to 200,
            Limits.LEDGER_NAME to 32, Limits.LIABILITY_NAME to 32, Limits.PLAN_NAME to 32,
            Limits.NICKNAME to 20, Limits.MEMBER_REMARK to 20, Limits.KEYWORD to 50,
            Limits.PASSWORD_MIN to 8, Limits.PASSWORD_MAX to 64, Limits.USERNAME_MIN to 4,
            Limits.USERNAME_MAX to 20, Limits.TAG_PER_RECORD to 10, Limits.CATEGORY_MAX_DEPTH to 3,
        ).forEach { (actual, expected) -> assertEquals(expected, actual) }
    }

    // ---------------- AssetRules / LoanRules ----------------

    @Test
    fun assetRulesZeroUnitsAndRemainingCap() {
        assertEquals(0L, AssetRules.extractionCost(0, 5, 5000, 5, 5000))
        assertEquals(5000L, AssetRules.extractionCost(5, 5, 5000, 5, 9999))
        assertEquals(8000L, AssetRules.extractionCost(4, 3, 8000, 5, 20000))
        assertEquals(999L, AssetRules.extractionCost(1, 10, 999, 10, 10000))
    }

    @Test
    fun loanRulesEdgeCases() {
        val zero = assertNotNull(LoanRules.split(0, 0, 0))
        assertEquals(0L, zero.principal)
        assertEquals(0L, zero.interest)
        val allInterest = assertNotNull(LoanRules.split(1000, 0, 1000))
        assertEquals(0L, allInterest.principal)
        assertEquals(1000L, allInterest.interest)
        assertNull(LoanRules.split(1000, 1001, null))
        assertNull(LoanRules.split(1000, null, 1001))
        assertNull(LoanRules.split(-5, -3, null))
        assertNull(LoanRules.split(1000, 500, 501))
        assertTrue(LoanRules.sumMatches(1000, null, null))
        assertTrue(LoanRules.sumMatches(1000, 1000, 0))
        assertTrue(LoanRules.sumMatches(1000, null, 1000)) // 任一项为空视为不校验
        assertFalse(LoanRules.sumMatches(1000, 500, 600))
    }

    // ---------------- LedgerPermissions / PlanPeriod ----------------

    @Test
    fun permissionCatalogHasNoDuplicatesAndExactCodes() {
        assertEquals(13, LedgerPermissions.ALL.size)
        assertEquals(LedgerPermissions.ALL.size, LedgerPermissions.ALL.toSet().size)
        assertEquals(LedgerPermissions.ALL, LedgerPermissions.SWITCHABLE + LedgerPermissions.OWNER_ONLY)
        assertTrue(LedgerPermissions.SWITCHABLE.containsAll(listOf("record.write", "account.write")))
        assertEquals(3, PlanPeriod.entries.size)
        assertEquals(1, PlanPeriod.MONTH.months)
        assertEquals("quarter", PlanPeriod.QUARTER.code)
        assertEquals("year", PlanPeriod.YEAR.code)
        assertNull(PlanPeriod.fromCode("MONTH"))
    }
}
