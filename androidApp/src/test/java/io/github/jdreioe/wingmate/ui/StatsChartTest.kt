package io.github.jdreioe.wingmate.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class StatsChartTest {
    @Test
    fun axisTopIsRoundAndNeverBelowTheLargestValue() {
        assertEquals(2.0, niceCeiling(0.4), 0.0)
        assertEquals(4.0, niceCeiling(3.0), 0.0)
        assertEquals(10.0, niceCeiling(10.0), 0.0)
        assertEquals(20.0, niceCeiling(11.0), 0.0)
        assertEquals(100.0, niceCeiling(81.0), 0.0)
    }
}
