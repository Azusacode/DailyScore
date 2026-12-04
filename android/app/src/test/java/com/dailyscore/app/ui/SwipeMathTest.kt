package com.dailyscore.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeMathTest {
    private val width = 360f
    private val reveal = 84f

    @Test
    fun `displayed tracks finger 1-to-1 before reveal width`() {
        assertEquals(-50f, DSSwipeMath.displayed(-50f, width, reveal), 0.01f)
        assertEquals(84f, DSSwipeMath.displayed(84f, width, reveal), 0.01f)
    }

    @Test
    fun `displayed applies resistance between reveal and half width`() {
        val d = DSSwipeMath.displayed(-124f, width, reveal)
        // -(84 + (124 - 84) * 0.45) = -102
        assertEquals(-102f, d, 0.01f)
        assertTrue(d > -124f)
    }

    @Test
    fun `displayed snaps to full width at or past half`() {
        assertEquals(-360f, DSSwipeMath.displayed(-180f, width, reveal), 0.01f)
        assertEquals(360f, DSSwipeMath.displayed(220f, width, reveal), 0.01f)
    }

    @Test
    fun `outcome commits past half or fast fling in same direction`() {
        assertEquals(SwipeOutcome.Commit, DSSwipeMath.outcome(-180f, -180f, width, reveal))
        assertEquals(SwipeOutcome.Commit, DSSwipeMath.outcome(-60f, -200f, width, reveal))
        // Opposite predicted direction does not commit
        assertEquals(SwipeOutcome.Reveal, DSSwipeMath.outcome(-60f, 200f, width, reveal))
    }

    @Test
    fun `outcome reveals or closes under half`() {
        assertEquals(SwipeOutcome.Reveal, DSSwipeMath.outcome(-60f, -60f, width, reveal))
        assertEquals(SwipeOutcome.Close, DSSwipeMath.outcome(-20f, -20f, width, reveal))
    }
}
