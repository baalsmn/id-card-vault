package vault

import kotlin.math.abs

/**
 * Finds the edges of a card that roughly fills a photo, using the strong straight
 * brightness steps that a card's border makes against the background.
 * Works on a small grayscale copy (values 0..255, row by row) and returns
 * left, top, right, bottom in that copy's pixels, or null when no clear card shape is found.
 */
object CardEdges {
    /** Each edge is searched for in this outer fraction of the image. */
    private const val BAND = 0.30f

    fun find(gray: IntArray, w: Int, h: Int, ratio: Float = 1.586f): IntArray? {
        require(gray.size == w * h)
        if (w < 40 || h < 25) return null
        // Measure only along the middle of each side, so the rounded corners and the background don't count.
        val y0 = h / 4; val y1 = h * 3 / 4
        val x0 = w / 4; val x1 = w * 3 / 4
        val cols = DoubleArray(w)
        for (x in 1 until w - 1) {
            var s = 0.0
            for (y in y0 until y1) s += abs(gray[y * w + x + 1] - gray[y * w + x - 1])
            cols[x] = s / (y1 - y0)
        }
        val rows = DoubleArray(h)
        for (y in 1 until h - 1) {
            var s = 0.0
            for (x in x0 until x1) s += abs(gray[(y + 1) * w + x] - gray[(y - 1) * w + x])
            rows[y] = s / (x1 - x0)
        }
        val left = peak(cols, 1, (w * BAND).toInt()) ?: return null
        val right = peak(cols, (w * (1 - BAND)).toInt(), w - 1) ?: return null
        val top = peak(rows, 1, (h * BAND).toInt()) ?: return null
        val bottom = peak(rows, (h * (1 - BAND)).toInt(), h - 1) ?: return null
        val found = (right - left).toFloat() / (bottom - top)
        // A wrong guess usually gives the wrong shape; then keep the framed photo instead.
        if (found < ratio * 0.85f || found > ratio * 1.15f) return null
        return intArrayOf(left, top, right, bottom)
    }

    /** Strongest position in from..to-1, if it clearly stands out from the rest of that range. */
    private fun peak(v: DoubleArray, from: Int, to: Int): Int? {
        if (to - from < 3) return null
        var best = from
        var sum = 0.0
        for (i in from until to) { sum += v[i]; if (v[i] > v[best]) best = i }
        val mean = sum / (to - from)
        return best.takeIf { v[it] > 12 && v[it] > mean * 2.5 }
    }
}
