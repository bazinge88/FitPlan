package com.suyi.fit

import com.suyi.fit.ui.workout.parsePrNumber
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PrHintParserTest {

    @Test
    fun parsesLastNumberSoE1RmDoesNotConfuseThePRBadge() {
        assertEquals(6.5, parsePrNumber("历史最佳 e1RM 6.5kg")!!, 1e-6)
        assertEquals(12.5, parsePrNumber("历史最佳 12.5kg")!!, 1e-6)
        assertEquals(30.0, parsePrNumber("历史最佳保持 30s")!!, 1e-6)
        assertNull(parsePrNumber(null))
    }
}
