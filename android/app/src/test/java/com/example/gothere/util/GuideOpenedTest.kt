package com.example.gothere.util

import com.example.gothere.ui.ResourceTool
import com.example.gothere.ui.guideName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GuideOpenedTest {
    @Test
    fun eventNameMatchesIosAndDecisionQuery() {
        assertEquals("guide_opened", Analytics.GUIDE_OPENED)
    }

    @Test
    fun everyToolExceptCompareHasASnakeCaseGuideName() {
        for (tool in ResourceTool.values()) {
            val name = tool.guideName()
            if (tool == ResourceTool.Compare) {
                assertNull(name)
            } else {
                requireNotNull(name)
                assertEquals(name, name.lowercase())
                assert(Regex("[a-z_]+").matches(name)) { "bad guide name $name" }
            }
        }
    }

    @Test
    fun namesMatchIos() {
        assertEquals("move_cost", ResourceTool.CostCalc.guideName())
        assertEquals("start_here", ResourceTool.StartHere.guideName())
        assertEquals("care_continuity", ResourceTool.CareContinuity.guideName())
    }
}
