package com.example.data.remote

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The operator gate behind the ad-request queue (030). This is the
 * client-side mirror of the email check inside the approval RPCs: it only
 * decides whether the queue is shown, never whether a call is allowed.
 */
class OperatorGateTest {

    @Test
    fun operatorEmailMatchesExactly() {
        assertTrue(isOperatorEmail("www.toufik.bendjeddah@gmail.com"))
    }

    @Test
    fun operatorEmailMatchIgnoresCaseAnd surroundingSpace() {
        assertTrue(isOperatorEmail(" WWW.TOUFIK.BENDJEDDAH@GMAIL.COM "))
    }

    @Test
    fun otherEmailsAreRejected() {
        assertFalse(isOperatorEmail("craftsman@example.dz"))
        assertFalse(isOperatorEmail("www.toufik.bendjeddah@gmail.com.evil.example"))
        assertFalse(isOperatorEmail("www.toufik.bendjeddah@gmail.co"))
    }

    @Test
    fun blankAndNullEmailsAreRejected() {
        assertFalse(isOperatorEmail(""))
        assertFalse(isOperatorEmail("   "))
        assertFalse(isOperatorEmail(null))
    }
}
