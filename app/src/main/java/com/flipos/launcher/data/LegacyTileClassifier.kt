package com.flipos.launcher.data

/** Conservative, pixel-only legacy-plate detection. No Android APIs; easy to unit test. */
internal object LegacyTileClassifier {
    data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
    }
    data class Plate(val bounds: Bounds, val uniformEdgeColor: Int?)

    fun classify(pixels: IntArray, width: Int, height: Int): Plate? {
        if (width < 8 || height < 8 || pixels.size != width * height) return null
        fun at(x: Int, y: Int) = pixels[y * width + x]
        fun opaque(x: Int, y: Int) = (at(x, y) ushr 24) >= 224
        // Ignore faint antialiasing or shadows outside the real plate.
        var l = width
        var t = height
        var r = -1
        var b = -1
        var count = 0
        for (y in 0 until height) for (x in 0 until width) {
            if (opaque(x, y)) {
                l = minOf(l, x); t = minOf(t, y); r = maxOf(r, x); b = maxOf(b, y)
                count++
            }
        }
        if (r < l || b < t) return null
        val box = Bounds(l, t, r + 1, b + 1)
        if (minOf(box.width, box.height) < 8 ||
            minOf(box.width, box.height).toFloat() / maxOf(box.width, box.height) < 0.92f ||
            count.toFloat() / (box.width * box.height) < 0.84f) return null
        // A plate has almost continuous opaque middle sections on all four edges.
        // This deliberately excludes circular discs, silhouettes and sparse pixel art.
        val ix = maxOf(1, box.width / 20)
        val iy = maxOf(1, box.height / 20)
        val xs = (box.left + box.width / 4) until (box.right - box.width / 4)
        val ys = (box.top + box.height / 4) until (box.bottom - box.height / 4)
        val top = box.top + iy
        val bottom = box.bottom - 1 - iy
        val left = box.left + ix
        val right = box.right - 1 - ix
        if (xs.count { opaque(it, top) } < xs.count() * 0.85f ||
            xs.count { opaque(it, bottom) } < xs.count() * 0.85f ||
            ys.count { opaque(left, it) } < ys.count() * 0.85f ||
            ys.count { opaque(right, it) } < ys.count() * 0.85f) return null

        val midX = box.left + box.width / 2
        val midY = box.top + box.height / 2
        val samples = listOf(at(midX, top), at(midX, bottom), at(left, midY), at(right, midY))
        val first = samples.first()
        val uniform = samples.all { p ->
            (p ushr 24) >= 224 && listOf(0, 8, 16).all { shift ->
                kotlin.math.abs(((p ushr shift) and 255) - ((first ushr shift) and 255)) <= 20
            }
        }
        return Plate(box, if (uniform) first or (255 shl 24) else null)
    }
}
