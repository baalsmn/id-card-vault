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
        assertEquals(40.0, e[0].toDouble(), 2.0); assertEquals(25.0, e[1].toDouble(), 2.0); assertEquals(360.0, e[2].toDouble(), 2.0); assertEquals(227.0, e[3].toDouble(), 2.0)
    }

    @Test fun plainPhotoGivesNothing() {
        assertNull(CardEdges.find(IntArray(400 * 300) { 120 }, 400, 300))
    }

    @Test fun wrongShapeIsRejected() {
        assertNull(CardEdges.find(image(400, 300, 40, 25, 360, 100), 400, 300))
    }
}
