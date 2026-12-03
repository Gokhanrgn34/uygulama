package com.ridetrackpro

import org.junit.Assert.assertEquals
import org.junit.Test

class NavMathTest {
    private val road = listOf(NavMath.P(41.0, 29.0), NavMath.P(41.001, 29.0), NavMath.P(41.001, 29.001))
    private val cum = NavMath.cumulative(road)

    @Test fun distanceAlongNorth() = assertEquals(111.32, cum[1], 0.5)

    @Test fun matchesMiddleOfFirstSegment() {
        val m = NavMath.match(NavMath.P(41.0005, 29.0001), road, cum)
        assertEquals(0, m.segment)
        assertEquals(8.4, m.off, 0.5)
        assertEquals(55.66, m.along, 0.5)
    }

    @Test fun clampsBeforeStart() = assertEquals(0.0, NavMath.match(NavMath.P(40.999, 29.0), road, cum).along, 0.01)

    @Test fun decodesPrecisionSixPolyline() {
        // (0.000001, -0.000001)
        val p = NavMath.decode("A@").single()
        assertEquals(0.000001, p.lat, 1e-9)
        assertEquals(-0.000001, p.lon, 1e-9)
    }
}
