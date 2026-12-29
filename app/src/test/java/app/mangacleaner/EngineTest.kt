package app.mangacleaner

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class EngineTest {
    @Test
    fun maskHelpers() {
        val w = 20
        val ring = BooleanArray(w * w) { val x = it % w; val y = it / w; x in 5..14 && y in 5..14 && !(x in 7..12 && y in 7..12) }
        val filled = fillHoles(ring, w, w)
        assertTrue(filled[10 * w + 10])
        assertFalse(filled[0])
        val dot = BooleanArray(w * w) { it == 10 * w + 10 }
        assertEquals(25, morph(dot, w, w, 2, true).count { it })
        assertEquals(0, morph(dot, w, w, 1, false).count { it })
    }

    @Test
    fun weakGuessesAreDropped() {
        val w = 30
        val score = FloatArray(w * w) { val x = it % w; val y = it / w
            if (y in 2..6 && x in 2..6) 0.99f else if (y in 20..24 && x in 20..24) 0.7f else 0f }
        val kept = keepConfident(score, w, w)
        assertTrue(kept[4 * w + 4])
        assertFalse(kept[22 * w + 22])
    }

    @Test
    fun outlineSnapKeepsThickStrokesAndIgnoresThinLines() {
        val w = 60
        val img = Img(w, w, IntArray(w * w) { val y = it / w; if (y in 20..29 || y == 45) -0x1000000 else -1 })
        val snapped = snapOutline(img, BooleanArray(w * w) { true })
        assertTrue(snapped[25 * w + 30])
        assertFalse(snapped[45 * w + 30])
    }

    // Runs the real models when they are present. SAMPLE_PAGE is a binary PGM of any page with lettering.
    @Test
    fun modelsChangeOnlyMaskedPixels() {
        val models = File("src/main/assets/models")
        val page = System.getenv("SAMPLE_PAGE")
        assumeTrue(page != null && File(models, "lama.onnx").exists())
        val img = readPgm(File(page!!))
        Engine(models).use { engine ->
            val text = engine.textMask(img)
            assertTrue("detector found no lettering", text.count { it } > 500)
            val mask = snapText(BooleanArray(text.size) { true }, text, img.w, img.h)
            val before = img.px.copyOf()
            engine.redraw(img, mask)
            assertArrayEquals(
                IntArray(before.size) { if (mask[it]) 0 else before[it] },
                IntArray(before.size) { if (mask[it]) 0 else img.px[it] },
            )
            save(img, "build/redrawn.pgm")
            val crop = Img(300, 260, IntArray(300 * 260) { img.px[(it / 300) * img.w + it % 300] })
            val up = engine.upscale(crop)
            assertEquals(600, up.w)
            save(up, "build/upscaled.pgm")
        }
    }

    private fun readPgm(file: File): Img {
        val bytes = file.readBytes()
        val head = String(bytes, 0, minOf(40, bytes.size)).split(Regex("\\s+"))
        val (w, h) = head[1].toInt() to head[2].toInt()
        val start = bytes.size - w * h
        return Img(w, h, IntArray(w * h) { (bytes[start + it].toInt() and 255) * 0x010101 or (255 shl 24) })
    }

    private fun save(img: Img, path: String) {
        File(path).writeBytes("P5\n${img.w} ${img.h}\n255\n".toByteArray() + ByteArray(img.px.size) { img.px[it].toByte() })
    }
}
