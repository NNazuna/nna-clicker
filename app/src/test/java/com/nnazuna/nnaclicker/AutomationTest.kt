package com.nnazuna.nnaclicker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutomationTest {
    private val recs = listOf(
        Recording("a1", "Farm gold", 0L, mutableListOf()),
        Recording("b2", "Daily login ", 0L, mutableListOf()),
    )

    @Test fun findsByIdFirst() {
        assertEquals("b2", Automation.resolve(recs, "b2", "Farm gold")?.id)
    }

    @Test fun findsByNameIgnoringCaseAndSpaces() {
        assertEquals("b2", Automation.resolve(recs, null, "  daily LOGIN")?.id)
    }

    @Test fun unknownNameOrIdGivesNull() {
        assertNull(Automation.resolve(recs, null, "nope"))
        assertNull(Automation.resolve(recs, "zz", null))
    }

    @Test fun nothingGivenGivesNull() {
        assertNull(Automation.resolve(recs, null, null))
        assertNull(Automation.resolve(recs, "", "  "))
    }
}
