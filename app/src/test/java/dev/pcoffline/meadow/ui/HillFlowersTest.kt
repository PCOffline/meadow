package dev.pcoffline.meadow.ui

import dev.pcoffline.meadow.ui.components.BIG_BUTTERFLY_DP
import dev.pcoffline.meadow.ui.components.HILL_FLOWERS
import dev.pcoffline.meadow.ui.components.SMALL_BUTTERFLY_DP
import dev.pcoffline.meadow.ui.components.hillFlowerWidthDp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The little flowers on the hills: as many as before, spread over both hills (#87), five petals
 * and a middle, 20% wider than the theme's plants drawn small were (#217).
 */
class HillFlowersTest {
    @Test
    fun `there are as many as before`() = assertEquals(6, HILL_FLOWERS.size)

    @Test
    fun `they spread from the back hill to the front one`() {
        val downs = HILL_FLOWERS.map { it.down }
        // They were all in a band 0.14 of the height deep.
        assertTrue("spread ${downs.max() - downs.min()}", downs.max() - downs.min() >= 0.25f)
        // Next to each other, one is on the back hill and the next on the front one.
        HILL_FLOWERS.zipWithNext().forEach { (a, b) -> assertTrue("$a then $b", (a.down < 0.75f) != (b.down < 0.75f)) }
    }

    @Test
    fun `each is 20% wider than the theme's plants drawn small, and keeps its place`() {
        // The plants of #196 were drawn within 3.2 dp of their middle, before each flower's scale.
        HILL_FLOWERS.forEach { assertEquals("$it", 2 * 3.2f * it.scale * 1.2f, hillFlowerWidthDp(it), 0.001f) }
        assertEquals(listOf(0.08f, 0.21f, 0.37f, 0.63f, 0.78f, 0.91f), HILL_FLOWERS.map { it.x })
        assertEquals(listOf(0.66f, 0.90f, 0.60f, 0.93f, 0.64f, 0.88f), HILL_FLOWERS.map { it.down })
    }

    @Test
    fun `each is smaller than the butterfly beside it`() {
        // The small butterfly flies higher, over the back hill; the big one lower, over the front.
        HILL_FLOWERS.forEach {
            val width = hillFlowerWidthDp(it)
            val butterfly = if (it.down < 0.75f) SMALL_BUTTERFLY_DP else BIG_BUTTERFLY_DP
            assertTrue("$it is $width dp, the butterfly $butterfly dp", width < butterfly)
        }
    }

    @Test
    fun `the ones further back are smaller`() {
        val back = HILL_FLOWERS.filter { it.down < 0.75f }.maxOf { hillFlowerWidthDp(it) }
        val front = HILL_FLOWERS.filter { it.down >= 0.75f }.minOf { hillFlowerWidthDp(it) }
        assertTrue(back < front)
    }

    @Test
    fun `each stays inside the hills, under the back hill's top, in a header 100 dp tall or more`() {
        for (height in listOf(100f, 140f, 200f, 340f)) {
            HILL_FLOWERS.forEach {
                val half = hillFlowerWidthDp(it) / 2
                val middle = height * it.down
                assertTrue("$it in $height dp: top ${middle - half}", middle - half > height * backHillTop(it.x))
                assertTrue("$it in $height dp: bottom ${middle + half}", middle + half < height)
            }
        }
    }

    /** How far down the back hill's top is at [x], as shares of the size (MeadowHills, at full rise). */
    private fun backHillTop(x: Float): Float {
        fun bezier(a: Float, b: Float, c: Float, d: Float, t: Float) =
            (1 - t) * (1 - t) * (1 - t) * a + 3 * (1 - t) * (1 - t) * t * b + 3 * (1 - t) * t * t * c + t * t * t * d
        val t = (0..1000).map { it / 1000f }.minBy { abs(bezier(0f, 0.25f, 0.55f, 1f, it) - x) }
        return bezier(0.55f, 0.30f, 0.70f, 0.38f, t)
    }
}
