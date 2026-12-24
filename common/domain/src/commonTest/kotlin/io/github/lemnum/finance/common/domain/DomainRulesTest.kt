package io.github.lemnum.finance.common.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DomainRulesTest {

    @Test
    fun sha256MatchesKnownVectors() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Sha256.hex(""))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.hex("abc"))
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            Sha256.hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"),
        )
        assertEquals("72726d8818f693066ceb69afa364218b692e62ea92b385782363780f47529c21", Sha256.hex("中文"))
        assertEquals("b35439a4ac6f0948b6d6f9e3c6af0f5f590ce20f1bde7090ef7970686ec6738a", Sha256.hex("a".repeat(56)))
        assertEquals("ffe054fe7ae0cb6dc65c3af9b61d5209f439851db43d0ba5997337df154668eb", Sha256.hex("a".repeat(64)))
        assertEquals("41edece42d63e8d9bf515a9ba6932e1c20cbc9f5a5d134645adb5db1b9737ea3", Sha256.hex("a".repeat(1000)))
    }

    @Test
    fun recordChainHashJoinsSeqContentAndPrev() {
        val content = CanonicalJson.objectText(arrayOf("a", "b"), arrayOf<Any?>(1L, "x"))
        assertEquals("""{"a":1,"b":"x"}""", content)
        assertEquals(Sha256.hex("1$content$content"), RecordChain.hash(1, content, content))
        assertEquals(Sha256.hex("2{}null"), RecordChain.hash(2, "{}", null))
    }

    @Test
    fun effectiveIdsResolvesReversalAndCorrection() {
        val links = listOf(
            RecordChain.Link("a1", "L1", RecordChain.ROLE_NORMAL, null),
            RecordChain.Link("r1", "L1", RecordChain.ROLE_REVERSAL, "a1"),
            RecordChain.Link("a2", "L1", RecordChain.ROLE_CORRECTION, null),
            RecordChain.Link("b1", "L2", RecordChain.ROLE_NORMAL, null),
            RecordChain.Link("b2", "L2", RecordChain.ROLE_NORMAL, null),
        )
        val effective = RecordChain.effectiveIds(links)
        assertEquals(mapOf("L1" to "a2", "L2" to "b2"), effective)
    }

    @Test
    fun effectiveIdsDropsDeletedLogicalRecord() {
        val links = listOf(
            RecordChain.Link("a1", "L1", RecordChain.ROLE_NORMAL, null),
            RecordChain.Link("r1", "L1", RecordChain.ROLE_REVERSAL, "a1"),
        )
        assertTrue(RecordChain.effectiveIds(links).isEmpty())
    }

    @Test
    fun planCycleAdvancesWithMonthEndClamping() {
        val jan31 = assertNotNull(BusinessDate.parse("2026-01-31"))
        assertEquals("2026-02-28", PlanCycle.advance(PlanPeriod.MONTH, jan31, 1).toString())
        assertEquals("2028-02-29", PlanCycle.advance(PlanPeriod.YEAR, assertNotNull(BusinessDate.parse("2024-02-29")), 4).toString())
        assertEquals("2026-07-30", PlanCycle.advance(PlanPeriod.QUARTER, assertNotNull(BusinessDate.parse("2026-04-30")), 1).toString())
        assertEquals("2026-03-15", PlanCycle.advanceText(PlanPeriod.MONTH, "2026-02-15", 1))
    }

    @Test
    fun planCycleResumeShiftAndCursorRules() {
        val anchor = assertNotNull(BusinessDate.parse("2026-11-15"))
        val today = assertNotNull(BusinessDate.parse("2027-01-15"))
        assertEquals(2, PlanCycle.resumeShift(PlanPeriod.MONTH, anchor, today))
        assertEquals(0, PlanCycle.resumeShift(PlanPeriod.MONTH, anchor, anchor))
        assertEquals(2, PlanCycle.nextOccurrence(1))
        assertEquals(3, PlanCycle.nextPeriodNo(2))
        assertNull(PlanCycle.nextPeriodNo(null))
        assertTrue(PlanCycle.exceedsTotal(6, 5))
        assertFalse(PlanCycle.exceedsTotal(5, 5))
        assertFalse(PlanCycle.exceedsTotal(null, 5))
        assertFalse(PlanCycle.exceedsTotal(6, null))
        assertEquals(PlanStatus.PAUSED, PlanStatus.fromCode("paused"))
        assertNull(PendingStatus.fromCode("unknown"))
    }

    @Test
    fun budgetPeriodValidatesTypeAndKey() {
        assertTrue(BudgetPeriod.isValid("month", "2026-01"))
        assertTrue(BudgetPeriod.isValid("month", "2026-12"))
        assertFalse(BudgetPeriod.isValid("month", "2026-00"))
        assertFalse(BudgetPeriod.isValid("month", "2026-13"))
        assertFalse(BudgetPeriod.isValid("month", "2026-1"))
        assertTrue(BudgetPeriod.isValid("year", "2026"))
        assertFalse(BudgetPeriod.isValid("year", "2026-01"))
        assertFalse(BudgetPeriod.isValid("quarter", "2026"))
        assertFalse(BudgetPeriod.isValid("month", null))
    }

    @Test
    fun masterRulesValidateEnumsTailNoAndAssetTransition() {
        assertTrue(MasterRules.isValidAccountType("credit_card"))
        assertFalse(MasterRules.isValidAccountType("wallet"))
        assertTrue(MasterRules.isValidTailNo(null))
        assertTrue(MasterRules.isValidTailNo("1234"))
        assertFalse(MasterRules.isValidTailNo("123"))
        assertFalse(MasterRules.isValidTailNo("12a4"))
        assertTrue(MasterRules.isValidAssetType("stock"))
        assertFalse(MasterRules.isValidAssetType("coin"))
        assertTrue(MasterRules.isValidLiabilityType("mortgage"))
        assertTrue(MasterRules.isValidLiabilityMode("borrow"))
        assertFalse(MasterRules.isValidLiabilityMode("buy"))
        assertTrue(MasterRules.canTransitionAsset("holding", "matured"))
        assertTrue(MasterRules.canTransitionAsset("holding", "disposed"))
        assertTrue(MasterRules.canTransitionAsset("matured", "sold"))
        assertFalse(MasterRules.canTransitionAsset("holding", "sold"))
        assertFalse(MasterRules.canTransitionAsset("sold", "holding"))
        assertTrue(MasterRules.clearsAsset(3, 3))
        assertFalse(MasterRules.clearsAsset(3, 2))
    }

    @Test
    fun assetRulesRoundsExtractionCostAndCapsAtRemaining() {
        assertEquals(3333L, AssetRules.extractionCost(1, 3, 10000, 3, 10000))
        assertEquals(6667L, AssetRules.extractionCost(2, 3, 10000, 3, 10000))
        assertEquals(10000L, AssetRules.extractionCost(3, 3, 10000, 3, 10000))
        assertEquals(6667L, AssetRules.extractionCost(2, 5, 6667, 3, 10000))
    }

    @Test
    fun loanRulesNormalizePrincipalAndInterest() {
        val a = assertNotNull(LoanRules.split(1000, 600, null))
        assertEquals(600L, a.principal)
        assertEquals(400L, a.interest)
        val b = assertNotNull(LoanRules.split(1000, null, 300))
        assertEquals(700L, b.principal)
        assertEquals(300L, b.interest)
        assertNull(LoanRules.split(1000, 600, 500))
        assertNull(LoanRules.split(1000, 1200, null))
        assertNull(LoanRules.split(1000, -1, 1001))
        assertNull(LoanRules.split(1000, null, null))
        assertTrue(LoanRules.sumMatches(1000, 600, 400))
        assertTrue(LoanRules.sumMatches(1000, 600, null))
        assertFalse(LoanRules.sumMatches(1000, 600, 500))
    }
}
