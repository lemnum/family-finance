package io.github.lemnum.finance.common.business

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BusinessRulesTest {

    @Test
    fun authRulesMatchServerValidation() {
        assertTrue(AuthRules.isValidPhone("13800138000"))
        assertTrue(AuthRules.isValidPhone("13900001111"))
        assertFalse(AuthRules.isValidPhone("12800138000"))
        assertFalse(AuthRules.isValidPhone("1380013800"))
        assertFalse(AuthRules.isValidPhone(null))

        assertTrue(AuthRules.isValidUsername("user_01"))
        assertTrue(AuthRules.isValidUsername("a123"))
        assertFalse(AuthRules.isValidUsername("ab1"))
        assertFalse(AuthRules.isValidUsername("User01"))
        assertFalse(AuthRules.isValidUsername("1user"))
        assertFalse(AuthRules.isValidUsername("a".repeat(21)))

        assertTrue(AuthRules.isValidInviteCode("ABCD2345"))
        assertTrue(AuthRules.isValidInviteCode(" abcd2345 "))
        assertFalse(AuthRules.isValidInviteCode("ABCD234")) // 7 位
        assertFalse(AuthRules.isValidInviteCode("ABCD0O1L")) // 含易混淆字符
        assertEquals("ABCD2345", AuthRules.normalizeInviteCode(" abcd2345 "))

        assertTrue(AuthRules.isValidPassword("abcd1234"))
        assertFalse(AuthRules.isValidPassword("abcd123"))
        assertFalse(AuthRules.isValidPassword("abcdefgh"))
        assertFalse(AuthRules.isValidPassword("12345678"))
        assertFalse(AuthRules.isValidPassword("a1".repeat(33)))
    }

    @Test
    fun ledgerRoleRules() {
        assertEquals("创建者", LedgerRoleRules.roleText(true, LedgerRoleRules.AUDITOR))
        assertEquals("审计者", LedgerRoleRules.roleText(false, LedgerRoleRules.AUDITOR))
        assertEquals("维护者", LedgerRoleRules.roleText(false, LedgerRoleRules.MAINTAINER))
        assertTrue(LedgerRoleRules.canGrantPermission(LedgerRoleRules.MAINTAINER, true))
        assertFalse(LedgerRoleRules.canGrantPermission(LedgerRoleRules.AUDITOR, true))
        assertTrue(LedgerRoleRules.canGrantPermission(LedgerRoleRules.AUDITOR, false))
    }

    @Test
    fun moneyInputParsesAndFormatsYuan() {
        assertEquals(150L, MoneyInput.parseCents("1.5"))
        assertEquals(120L, MoneyInput.parseCents("1.20"))
        assertEquals(100L, MoneyInput.parseCents("1"))
        assertEquals(1L, MoneyInput.parseCents("0.01"))
        assertEquals(-5L, MoneyInput.parseCents("-0.05"))
        assertEquals(120L, MoneyInput.parseCents(" 01.20 "))
        assertNull(MoneyInput.parseCents("1.234"))
        assertNull(MoneyInput.parseCents(".5"))
        assertNull(MoneyInput.parseCents(""))
        assertNull(MoneyInput.parseCents("1,000"))
        assertNull(MoneyInput.parseCents(null))
        assertNull(MoneyInput.positiveCents("0"))
        assertNull(MoneyInput.positiveCents("-1"))
        assertEquals(1L, MoneyInput.positiveCents("0.01"))

        assertEquals("12,345.67", MoneyInput.formatCents(1234567))
        assertEquals("0.05", MoneyInput.formatCents(5))
        assertEquals("100.00", MoneyInput.formatCents(10000))
        assertEquals("-1,000.00", MoneyInput.formatCents(-100000))
    }
}
