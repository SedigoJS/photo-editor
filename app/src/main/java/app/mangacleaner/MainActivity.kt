package app.mangacleaner

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.concurrent.Executors

private const val PICK = 1
private const val MAX_PIXELS = 12_000_000

class MainActivity : Activity() {
    private lateinit var view: PageView
    private lateinit var status: TextView
    private val buttons = ArrayList<View>()
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var engine: Engine

    private var img: Img? = null
    private var original: Bitmap? = null
    private var mask = BooleanArray(0)
    private var textMask: BooleanArray? = null
    private var mode = 0
    private var dirty = false
    private var busy = false

    // Each entry restores the state before one swipe or one redraw.
    private val history = ArrayDeque<() -> Unit>()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        engine = Engine(File(filesDir, "models"))
        build()
    }

    private fun build() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }
        fun row() = LinearLayout(this).also { root.addView(it, MATCH_PARENT, WRAP_CONTENT) }
        fun button(row: LinearLayout, label: String, action: () -> Unit) = Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { action() }
            row.addView(this, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            buttons.add(this)
        }

        val top = row()
        button(top, "Open") { confirmDiscard { pick() } }
        button(top, "Undo") { undo() }
        val compare = button(top, "Original") {}
        compare.contentDescription = "Hold to see the original page"
        compare.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.showOriginal = original
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.showOriginal = null
            }
            false
        }
        button(top, "Save") { save(false) }
        button(top, "Save 2x") { save(true) }

        // A fixed height, so a longer message never resizes the page and resets the zoom.
        status = TextView(this).apply { gravity = Gravity.CENTER; setLines(2); text = "Open a manga page to start." }
        root.addView(status, MATCH_PARENT, WRAP_CONTENT)

        view = PageView(this)
        view.onStroke = ::stroke
        root.addView(view, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        val modes = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL; gravity = Gravity.CENTER }
        listOf("Smart", "Outline", "Plain", "Erase").forEachIndexed { i, label ->
            modes.addView(RadioButton(this).apply {
                text = label
                id = i + 1
                minHeight = (48 * resources.displayMetrics.density).toInt()
                setPadding(0, 0, (12 * resources.displayMetrics.density).toInt(), 0)
            })
        }
        modes.check(1)
        modes.setOnCheckedChangeListener { _, id -> mode = id - 1 }
        root.addView(modes, MATCH_PARENT, WRAP_CONTENT)

        val size = SeekBar(this).apply {
            max = 76
            progress = 20
            contentDescription = "Brush size"
        }
        size.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) { view.brushDp = 4f + p }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        root.addView(size, MATCH_PARENT, (48 * resources.displayMetrics.density).toInt())

        button(row(), "Redraw marked areas") { redraw() }
        root.setBackgroundColor(Color.rgb(18, 18, 18))
        setContentView(root)
    }

    /** Runs slow work off the screen thread and locks the controls meanwhile. */
    private fun <T> work(message: String, job: () -> T, done: (T) -> Unit) {
        setBusy(true)
        status.text = message
        worker.execute {
            val result = runCatching(job)
            runOnUiThread {
                setBusy(false)
                result.onSuccess { status.text = ""; done(it) }
                    .onFailure { status.text = "That did not work: ${it.message ?: it.javaClass.simpleName}" }
            }
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        view.locked = value
        buttons.forEach { it.isEnabled = !value }
        if (value) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun progress(what: String): (Int, Int) -> Unit = { i, n -> runOnUiThread { status.text = "$what ${i + 1} of $n" } }

    // The models ship inside the app and are copied out once, because the runtime needs real files.
    private fun installModels() {
        val dir = File(filesDir, "models").apply { mkdirs() }
        for (name in assets.list("models").orEmpty()) {
            val target = File(dir, name)
            val size = assets.openFd("models/$name").use { it.length }
            if (target.length() == size) continue
            val temp = File(dir, "$name.part")
            assets.open("models/$name").use { from -> temp.outputStream().use { from.copyTo(it) } }
            check(temp.renameTo(target)) { "could not set up $name" }
        }
    }

    private fun pick() {
        startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), PICK)
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val uri = data?.data
        if (request == PICK && result == RESULT_OK && uri != null) load(uri)
    }

    private fun load(uri: Uri) = work("Opening the page…", {
        installModels()
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            require(info.size.width.toLong() * info.size.height <= MAX_PIXELS) { "the page is over 12 megapixels" }
        }.copy(Bitmap.Config.ARGB_8888, true)
        val px = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(px, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        for (i in px.indices) px[i] = px[i] or (255 shl 24)
        bitmap.setPixels(px, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        bitmap.setHasAlpha(false)
        Img(bitmap.width, bitmap.height, px) to bitmap
    }) { (page, bitmap) ->
        img = page
        original = bitmap.copy(Bitmap.Config.ARGB_8888, false)
        mask = BooleanArray(page.w * page.h)
        textMask = null
        history.clear()
        dirty = false
        view.setPage(bitmap)
        status.text = "Swipe over the lettering, then tap Redraw."
    }

    private fun stroke(swipe: BooleanArray) {
        val page = img ?: return
        val before = mask.copyOf()
        val chosen = mode
        if (chosen >= 2) {
            apply(before, swipe, erase = chosen == 3)
            return
        }
        work(if (chosen == 0) "Finding the lettering…" else "Finding the outlines…", {
            if (chosen == 1) snapOutline(page, swipe)
            else snapText(swipe, textMask ?: engine.textMask(page).also { textMask = it }, page.w, page.h)
        }) { found ->
            if (found.none { it }) status.text = "Nothing found there. Try Outline or Plain."
            else apply(before, found, erase = false)
        }
    }

    private fun apply(before: BooleanArray, change: BooleanArray, erase: Boolean) {
        remember { mask = before; view.setMask(mask) }
        mask = BooleanArray(before.size) { if (erase) before[it] && !change[it] else before[it] || change[it] }
        view.setMask(mask)
    }

    private fun remember(restore: () -> Unit) {
        history.addLast(restore)
        if (history.size > 12) history.removeFirst()
    }

    private fun undo() {
        history.removeLastOrNull()?.invoke()
    }

    private fun redraw() {
        val page = img ?: return
        if (mask.none { it }) {
            status.text = "Swipe over the lettering first."
            return
        }
        val marked = mask
        val where = marked.indices.filter { marked[it] }.toIntArray()
        val old = IntArray(where.size) { page.px[where[it]] }
        work("Redrawing…", { engine.redraw(page, marked, progress("Redrawing, part")) }) {
            remember {
                for (k in where.indices) page.px[where[k]] = old[k]
                mask = marked
                show(page)
            }
            mask = BooleanArray(marked.size)
            dirty = true
            show(page)
            status.text = "Done. Hold Original to compare, or swipe over leftovers and redraw again."
        }
    }

    private fun show(page: Img) {
        view.bitmap?.setPixels(page.px, 0, page.w, 0, 0, page.w, page.h)
        view.setMask(mask)
    }

    private fun save(upscale: Boolean) {
        val page = img ?: return
        work("Saving…", {
            val out = if (upscale) engine.upscale(page, progress("Upscaling, part")) else page
            val bitmap = Bitmap.createBitmap(out.px, out.w, out.h, Bitmap.Config.ARGB_8888)
            val name = "page-${System.currentTimeMillis()}${if (upscale) "-2x" else ""}.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/MangaCleaner")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = checkNotNull(contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) { "no space to save" }
            try {
                checkNotNull(contentResolver.openOutputStream(uri)).use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "could not write the file" }
                }
            } catch (e: Exception) {
                contentResolver.delete(uri, null, null)
                throw e
            }
            contentResolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            name
        }) { name ->
            dirty = false
            Toast.makeText(this, "Saved to Pictures/MangaCleaner", Toast.LENGTH_LONG).show()
            status.text = "Saved $name"
        }
    }

    private fun confirmDiscard(then: () -> Unit) {
        if (!dirty) return then()
        AlertDialog.Builder(this)
            .setMessage("This page has unsaved changes.")
            .setPositiveButton("Discard changes") { _, _ -> then() }
            .setNegativeButton("Keep editing", null)
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!busy) confirmDiscard { finish() }
    }

    override fun onDestroy() {
        worker.execute { engine.close() }
        worker.shutdown()
        super.onDestroy()
    }
}
