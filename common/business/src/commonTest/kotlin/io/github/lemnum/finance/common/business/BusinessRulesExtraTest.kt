package io.github.lemnum.finance.common.business

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** AuthRules / LedgerRoleRules / MoneyInput 的边界补充测试。 */
class BusinessRulesExtraTest {

    @Test
    fun authRulesPhoneBoundaries() {
        assertTrue(AuthRules.isValidPhone("13000000000"))
        assertTrue(AuthRules.isValidPhone("19999999999"))
        assertFalse(AuthRules.isValidPhone("10000000000"))
        assertFalse(AuthRules.isValidPhone("138001380001"))
        assertFalse(AuthRules.isValidPhone("1380013800a"))
        assertFalse(AuthRules.isValidPhone(""))
        assertEquals("^1[3-9]\\d{9}$", AuthRules.PHONE_REGEX)
    }

    @Test
    fun authRulesUsernameAndNicknameBoundaries() {
        assertTrue(AuthRules.isValidUsername("a123"))
        assertTrue(AuthRules.isValidUsername("a".repeat(20)))
        assertTrue(AuthRules.isValidUsername("a_b_c"))
        assertTrue(AuthRules.isValidUsername("abc_"))
        assertFalse(AuthRules.isValidUsername("a".repeat(21)))
        assertFalse(AuthRules.isValidUsername("_abcd"))
        assertFalse(AuthRules.isValidUsername("Abcd"))
        assertFalse(AuthRules.isValidUsername("abc"))
        assertFalse(AuthRules.isValidUsername(""))
        assertFalse(AuthRules.isValidUsername(null))

        assertTrue(AuthRules.isValidNickname(null))
        assertTrue(AuthRules.isValidNickname(""))
        assertTrue(AuthRules.isValidNickname("一".repeat(20)))
        assertFalse(AuthRules.isValidNickname("一".repeat(21)))
        assertEquals(20, AuthRules.NICKNAME_MAX)
    }

    @Test
    fun authRulesInviteCodeAndPasswordBoundaries() {
        assertTrue(AuthRules.isValidInviteCode("22222222"))
        assertTrue(AuthRules.isValidInviteCode("ZZZZZZZZ"))
        assertTrue(AuthRules.isValidInviteCode("  abcd2345\t"))
        assertFalse(AuthRules.isValidInviteCode(null))
        assertFalse(AuthRules.isValidInviteCode(""))
        assertFalse(AuthRules.isValidInviteCode("ABCD23456"))
        assertFalse(AuthRules.isValidInviteCode("ABCD234I"))
        assertFalse(AuthRules.isValidInviteCode("ABCD234O"))
        assertFalse(AuthRules.isValidInviteCode("ABCD2341"))
        assertFalse(AuthRules.isValidInviteCode("ABCD2340"))
        assertEquals("ABCD2345", AuthRules.normalizeInviteCode(" abcd2345 "))
        assertEquals(8, AuthRules.INVITE_CODE_LENGTH)
        assertEquals(31, AuthRules.INVITE_CODE_CHARSET.length)

        assertTrue(AuthRules.isValidPassword("a1" + "a".repeat(62))) // 64 位
        assertFalse(AuthRules.isValidPassword("a1" + "a".repeat(63))) // 65 位
        assertTrue(AuthRules.isValidPassword("!!!!a1!!"))
        assertFalse(AuthRules.isValidPassword("!!!!!!!!"))
        assertFalse(AuthRules.isValidPassword("12345678"))
        assertFalse(AuthRules.isValidPassword(null))
        assertFalse(AuthRules.isValidPassword(""))
        assertTrue(AuthRules.isValidUsername("a1_2"))
    }

    @Test
    fun ledgerRoleRulesMatrix() {
        assertEquals(listOf("maintainer", "auditor"), LedgerRoleRules.ROLE_CODES)
        assertTrue(LedgerRoleRules.isMaintainer("maintainer"))
        assertFalse(LedgerRoleRules.isMaintainer("auditor"))
        assertFalse(LedgerRoleRules.isMaintainer(null))
        assertTrue(LedgerRoleRules.isAuditor("auditor"))
        assertFalse(LedgerRoleRules.isAuditor("maintainer"))
        assertFalse(LedgerRoleRules.isAuditor(null))

        assertEquals("创建者", LedgerRoleRules.roleText(true, null))
        assertEquals("创建者", LedgerRoleRules.roleText(true, LedgerRoleRules.MAINTAINER))
        assertEquals("审计者", LedgerRoleRules.roleText(false, LedgerRoleRules.AUDITOR))
        assertEquals("维护者", LedgerRoleRules.roleText(false, LedgerRoleRules.MAINTAINER))
        assertEquals("维护者", LedgerRoleRules.roleText(false, null))
        assertEquals("维护者", LedgerRoleRules.roleText(false, "administrator"))

        assertFalse(LedgerRoleRules.canGrantPermission("auditor", true))
        assertTrue(LedgerRoleRules.canGrantPermission("auditor", false))
        assertTrue(LedgerRoleRules.canGrantPermission("maintainer", true))
        assertTrue(LedgerRoleRules.canGrantPermission(null, true))
    }

    @Test
    fun moneyInputEdgeCases() {
        assertEquals(0L, MoneyInput.parseCents("0"))
        assertEquals(0L, MoneyInput.parseCents("0.00"))
        assertEquals(0L, MoneyInput.parseCents("-0.00"))
        assertEquals(50L, MoneyInput.parseCents("00.50"))
        assertEquals(100L, MoneyInput.parseCents("1.0"))
        assertEquals(-1L, MoneyInput.parseCents("-0.01"))
        assertNull(MoneyInput.parseCents("1."))
        assertNull(MoneyInput.parseCents("+1"))
        assertNull(MoneyInput.parseCents("1.001"))
        assertNull(MoneyInput.parseCents("1 000"))
        assertNull(MoneyInput.parseCents("99999999999999999999"))

        assertNull(MoneyInput.positiveCents("0.00"))
        assertNull(MoneyInput.positiveCents(null))
        assertNull(MoneyInput.positiveCents("abc"))
        assertEquals(100L, MoneyInput.positiveCents("1.00"))

        assertEquals("0.00", MoneyInput.formatCents(0))
        assertEquals("-0.01", MoneyInput.formatCents(-1))
        assertEquals("0.01", MoneyInput.formatCents(1))
        assertEquals("9.99", MoneyInput.formatCents(999))
        assertEquals("999.99", MoneyInput.formatCents(99999))
        assertEquals("1,000.00", MoneyInput.formatCents(100000))
        assertEquals("12,345,678.90", MoneyInput.formatCents(1234567890))
        assertEquals("-12,345,678.90", MoneyInput.formatCents(-1234567890))
    }
}
