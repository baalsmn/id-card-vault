package vault

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class CardEdgesTest {
    private fun image(w: Int, h: Int, l: Int, t: Int, r: Int, b: Int, noise: Int = 10): IntArray {
        val rnd = Random(1)
        return IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val base = if (x in l until r && y in t until b) 200 else 60
            base + rnd.nextInt(noise)
        }
    }

    @Test fun findsCardInsideMargin() {
        val e = CardEdges.find(image(400, 300, 40, 25, 360, 227), 400, 300)!!
        assertEquals(40, e[0], 2); assertEquals(25, e[1], 2); assertEquals(360, e[2], 2); assertEquals(227, e[3], 2)
    }

    @Test fun plainPhotoGivesNothing() {
        assertNull(CardEdges.find(IntArray(400 * 300) { 120 }, 400, 300))
    }

    @Test fun wrongShapeIsRejected() {
        assertNull(CardEdges.find(image(400, 300, 40, 25, 360, 100), 400, 300))
    }
}
