package app.mangacleaner

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

// No Android imports here, so the unit tests run the exact code the app runs.

/** Opaque ARGB page. */
class Img(val w: Int, val h: Int, val px: IntArray) {
    fun gray(i: Int): Int {
        val p = px[i]
        return ((p shr 16 and 255) * 299 + (p shr 8 and 255) * 587 + (p and 255) * 114) / 1000
    }
}

/** Square dilation (grow=true) or erosion (grow=false) with radius r. */
fun morph(m: BooleanArray, w: Int, h: Int, r: Int, grow: Boolean): BooleanArray {
    fun pass(src: BooleanArray, lines: Int, len: Int, lineStep: Int, step: Int): BooleanArray {
        val out = BooleanArray(src.size)
        val sum = IntArray(len + 1)
        for (l in 0 until lines) {
            val o = l * lineStep
            for (i in 0 until len) sum[i + 1] = sum[i] + if (src[o + i * step]) 1 else 0
            for (i in 0 until len) {
                val a = maxOf(0, i - r)
                val b = minOf(len, i + r + 1)
                val n = sum[b] - sum[a]
                out[o + i * step] = if (grow) n > 0 else n == b - a
            }
        }
        return out
    }
    return pass(pass(m, h, w, w, 1), w, h, 1, w)
}

/** Sets every pixel that cannot be reached from the border without crossing the mask. */
fun fillHoles(m: BooleanArray, w: Int, h: Int): BooleanArray {
    val outside = BooleanArray(m.size)
    val stack = IntArray(m.size)
    var top = 0
    fun visit(i: Int) {
        if (!m[i] && !outside[i]) { outside[i] = true; stack[top++] = i }
    }
    for (x in 0 until w) { visit(x); visit((h - 1) * w + x) }
    for (y in 0 until h) { visit(y * w); visit(y * w + w - 1) }
    while (top > 0) {
        val i = stack[--top]
        val x = i % w
        if (x > 0) visit(i - 1)
        if (x < w - 1) visit(i + 1)
        if (i >= w) visit(i - w)
        if (i < m.size - w) visit(i + w)
    }
    return BooleanArray(m.size) { !outside[it] }
}

private infix fun BooleanArray.and(o: BooleanArray) = BooleanArray(size) { this[it] && o[it] }

/**
 * The detector also fires weakly on hair, glasses and clothing folds, while real lettering scores near 1.
 * Keeps a blob only if at least a tenth of it is near-certain.
 */
fun keepConfident(score: FloatArray, w: Int, h: Int): BooleanArray {
    val keep = BooleanArray(score.size)
    val seen = BooleanArray(score.size)
    val blob = IntArray(score.size)
    for (start in score.indices) {
        if (seen[start] || score[start] <= 0.3f) continue
        var n = 0
        var head = 0
        var sure = 0
        blob[n++] = start
        seen[start] = true
        while (head < n) {
            val i = blob[head++]
            if (score[i] > 0.95f) sure++
            val x = i % w
            val y = i / w
            for (dy in -1..1) for (dx in -1..1) {
                val nx = x + dx
                val ny = y + dy
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                val j = ny * w + nx
                if (!seen[j] && score[j] > 0.3f) { seen[j] = true; blob[n++] = j }
            }
        }
        if (sure * 10 >= n) for (k in 0 until n) keep[blob[k]] = true
    }
    return keep
}

/** Rough swipe to lettering: keep the text pixels under it, with holes and halo. */
fun snapText(stroke: BooleanArray, text: BooleanArray, w: Int, h: Int): BooleanArray {
    val near = morph(stroke, w, h, 10, true)
    return morph(fillHoles(text and near, w, h), w, h, 8, true) and near
}

/** For hollow sound effects: solid black strokes and halftone dots under the swipe. */
fun snapOutline(img: Img, stroke: BooleanArray): BooleanArray {
    val w = img.w
    val h = img.h
    val black = BooleanArray(w * h) { img.gray(it) < 45 }
    val thick = morph(morph(black, w, h, 3, false), w, h, 3, true)
    val out = morph(thick and stroke, w, h, 5, true)

    val dark = BooleanArray(w * h) { img.gray(it) < 110 }
    val seen = BooleanArray(w * h)
    val dots = BooleanArray(w * h)
    val comp = IntArray(w * h)
    for (start in 0 until w * h) {
        if (!dark[start] || seen[start]) continue
        var n = 0
        var head = 0
        comp[n++] = start
        seen[start] = true
        var x0 = w; var x1 = 0; var y0 = h; var y1 = 0
        var touches = false
        while (head < n) {
            val i = comp[head++]
            val x = i % w
            val y = i / w
            x0 = minOf(x0, x); x1 = maxOf(x1, x); y0 = minOf(y0, y); y1 = maxOf(y1, y)
            if (stroke[i]) touches = true
            for (dy in -1..1) for (dx in -1..1) {
                val nx = x + dx
                val ny = y + dy
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                val j = ny * w + nx
                if (dark[j] && !seen[j]) { seen[j] = true; comp[n++] = j }
            }
        }
        if (touches && n >= 4 && x1 - x0 < 14 && y1 - y0 < 14) for (k in 0 until n) dots[comp[k]] = true
    }
    val grownDots = morph(dots, w, h, 3, true)
    for (i in out.indices) if (grownDots[i]) out[i] = true
    return out
}

/** Tile origins that cover [0, size) with tiles of length n, step apart. */
private fun starts(size: Int, n: Int, step: Int): List<Int> =
    if (size <= n) listOf(0) else (0 until size - n step step).toList() + (size - n)

private fun floats(n: Int): FloatBuffer =
    ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

class Engine(private val models: File) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private var openName = ""
    private var open: OrtSession? = null

    // One model in memory at a time: together they are too big for a phone.
    private fun session(name: String): OrtSession {
        if (openName != name) {
            close()
            val options = OrtSession.SessionOptions()
            options.setIntraOpNumThreads(minOf(4, Runtime.getRuntime().availableProcessors()))
            open = env.createSession(File(models, name).path, options)
            openName = name
        }
        return open!!
    }

    override fun close() {
        open?.close()
        open = null
        openName = ""
    }

    private fun run(model: String, output: String, inputs: Map<String, Pair<FloatBuffer, LongArray>>): FloatArray {
        val tensors = inputs.mapValues { OnnxTensor.createTensor(env, it.value.first, it.value.second) }
        try {
            session(model).run(tensors, setOf(output)).use { result ->
                val buf = (result.get(0) as OnnxTensor).floatBuffer
                return FloatArray(buf.remaining()).also { buf.get(it) }
            }
        } finally {
            tensors.values.forEach { it.close() }
        }
    }

    /** Which pixels of the page are lettering, according to the text detector. */
    fun textMask(img: Img): BooleanArray {
        val n = 1024
        val score = FloatArray(img.w * img.h)
        // scale = page pixels per model pixel
        fun pass(ox: Int, oy: Int, scale: Float) {
            val input = floats(3 * n * n)
            for (y in 0 until n) for (x in 0 until n) {
                val sx = ox + (x * scale).toInt()
                val sy = oy + (y * scale).toInt()
                if (sx >= img.w || sy >= img.h) continue
                val v = img.gray(sy * img.w + sx) / 255f
                for (c in 0 until 3) input.put(c * n * n + y * n + x, v)
            }
            val seg = run("ctd.onnx", "seg", mapOf("images" to (input to longArrayOf(1, 3, 1024, 1024))))
            val spanX = minOf(img.w - ox, (n * scale).toInt())
            val spanY = minOf(img.h - oy, (n * scale).toInt())
            for (y in 0 until spanY) for (x in 0 until spanX) {
                val s = seg[minOf(n - 1, (y / scale).toInt()) * n + minOf(n - 1, (x / scale).toInt())]
                val i = (oy + y) * img.w + ox + x
                if (s > score[i]) score[i] = s
            }
        }
        for (y in starts(img.h, n, 768)) for (x in starts(img.w, n, 768)) pass(x, y, 1f)
        // Lettering taller than a tile is only recognised on the shrunken page.
        val whole = maxOf(img.w, img.h) / n.toFloat()
        if (whole > 1f) pass(0, 0, whole)
        return keepConfident(score, img.w, img.h)
    }

    /** Redraws the masked pixels in place. Every other pixel keeps its exact value. */
    fun redraw(img: Img, mask: BooleanArray, progress: (Int, Int) -> Unit = { _, _ -> }) {
        val n = 512
        val w = img.w
        val h = img.h
        val left = mask.copyOf()
        val gray = img.px.all { p -> (p shr 16 and 255) == (p and 255) && (p shr 8 and 255) == (p and 255) }
        val tiles = ArrayList<IntArray>()
        for (y in starts(h, n, 256)) for (x in starts(w, n, 256)) tiles.add(intArrayOf(x, y))
        tiles.forEachIndexed { t, (tx, ty) ->
            progress(t, tiles.size)
            // Only commit pixels away from the tile edge, unless it is the page edge.
            val x0 = if (tx > 0) tx + 64 else 0
            val y0 = if (ty > 0) ty + 64 else 0
            val x1 = if (tx < w - n) tx + 448 else w
            val y1 = if (ty < h - n) ty + 448 else h
            var needed = false
            for (y in y0 until y1) for (x in x0 until x1) if (left[y * w + x]) needed = true
            if (!needed) return@forEachIndexed

            val image = floats(3 * n * n)
            val hole = floats(n * n)
            for (y in 0 until n) for (x in 0 until n) {
                // Pages smaller than a tile repeat their edge pixels.
                val i = minOf(h - 1, ty + y) * w + minOf(w - 1, tx + x)
                if (left[i]) { hole.put(y * n + x, 1f); continue }
                for (c in 0 until 3) image.put(c * n * n + y * n + x, (img.px[i] shr (16 - 8 * c) and 255) / 255f)
            }
            val out = run(
                "lama.onnx", "output",
                mapOf("image" to (image to longArrayOf(1, 3, 512, 512)), "mask" to (hole to longArrayOf(1, 1, 512, 512))),
            )
            var max = 0f
            for (v in out) if (v > max) max = v
            val scale = if (max <= 1.5f) 255f else 1f
            for (y in y0 until y1) for (x in x0 until x1) {
                val i = y * w + x
                if (!left[i]) continue
                val j = (y - ty) * n + (x - tx)
                img.px[i] = rgb(out[j] * scale, out[n * n + j] * scale, out[2 * n * n + j] * scale, gray)
                left[i] = false
            }
        }
    }

    /** 2x upscale. */
    fun upscale(img: Img, progress: (Int, Int) -> Unit = { _, _ -> }): Img {
        val n = 256
        val pad = 8
        val step = n - 2 * pad
        val out = IntArray(img.w * img.h * 4)
        val outW = img.w * 2
        val gray = img.px.all { p -> (p shr 16 and 255) == (p and 255) && (p shr 8 and 255) == (p and 255) }
        fun mirror(v: Int, size: Int): Int {
            if (size == 1) return 0
            val m = Math.floorMod(v, 2 * size - 2)
            return if (m < size) m else 2 * size - 2 - m
        }
        val total = ((img.h + step - 1) / step) * ((img.w + step - 1) / step)
        var done = 0
        for (ty in 0 until img.h step step) for (tx in 0 until img.w step step) {
            progress(done++, total)
            val input = floats(3 * n * n)
            for (y in 0 until n) for (x in 0 until n) {
                val p = img.px[mirror(ty + y - pad, img.h) * img.w + mirror(tx + x - pad, img.w)]
                for (c in 0 until 3) input.put(c * n * n + y * n + x, (p shr (16 - 8 * c) and 255) / 255f)
            }
            val res = run("upscale.onnx", "y", mapOf("x" to (input to longArrayOf(1, 3, 256, 256))))
            val m = 2 * step
            for (y in 0 until minOf(m, 2 * (img.h - ty))) for (x in 0 until minOf(m, 2 * (img.w - tx))) {
                val j = y * m + x
                out[(2 * ty + y) * outW + 2 * tx + x] =
                    rgb(res[j] * 255, res[m * m + j] * 255, res[2 * m * m + j] * 255, gray)
            }
        }
        return Img(outW, img.h * 2, out)
    }

    private fun rgb(r: Float, g: Float, b: Float, gray: Boolean): Int {
        fun c(v: Float) = (v + 0.5f).toInt().coerceIn(0, 255)
        // Black and white pages must not pick up a colour tint.
        if (gray) return c((r + g + b) / 3) * 0x010101 or (255 shl 24)
        return (255 shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b)
    }
}
