package app.mangacleaner

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.system.Os
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.concurrent.Executors

private const val PICK = 1
private const val LATEST = "https://github.com/SedigoJS/photo-editor/releases/latest"
private const val MAX_PIXELS = 12_000_000

private val BAR = Color.parseColor("#1D1A17")
private val CANVAS = Color.parseColor("#24201C")
private val LINE = Color.parseColor("#37312B")
private val TEXT = Color.parseColor("#EDE9E4")
private val MUTED = Color.parseColor("#A89F94")
private val ACCENT = Color.parseColor("#F0B35A")
private val ON_ACCENT = Color.parseColor("#24180A")
private val SELECTED = Color.parseColor("#3A3022")
private val SELECTED_LINE = Color.parseColor("#66532F")

private class Step(val undo: () -> Unit, val redo: () -> Unit)

class MainActivity : Activity() {
    private lateinit var view: PageView
    private lateinit var status: TextView
    private lateinit var badge: TextView
    private lateinit var fileName: TextView
    private lateinit var fileSize: TextView
    private lateinit var zoomLabel: TextView
    private lateinit var redrawButton: LinearLayout
    private val modeButtons = ArrayList<LinearLayout>()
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
    private var redraws = 0

    private val undoSteps = ArrayDeque<Step>()
    private val redoSteps = ArrayDeque<Step>()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // Must be set before ONNX Runtime first loads.
        Os.setenv("ORT_DISABLE_TELEMETRY", "1", true)
        engine = Engine(File(filesDir, "models"))
        build()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun shape(fill: Int, stroke: Int = Color.TRANSPARENT) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(8).toFloat()
        setStroke(dp(1), stroke)
    }

    private fun pressable(background: GradientDrawable) =
        RippleDrawable(ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), background, shape(Color.WHITE))

    private fun label(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
    }

    private fun icon(res: Int, color: Int) = ImageView(this).apply {
        setImageResource(res)
        imageTintList = ColorStateList.valueOf(color)
    }

    /** An icon with an optional caption, used for every button in the design. */
    private fun button(
        res: Int,
        caption: String?,
        description: String,
        vertical: Boolean = false,
        color: Int = TEXT,
        action: () -> Unit,
    ) = LinearLayout(this).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        setPadding(dp(8), dp(4), dp(8), dp(4))
        contentDescription = description
        isClickable = true
        isFocusable = true
        background = pressable(shape(Color.TRANSPARENT))
        addView(icon(res, color))
        if (caption != null) {
            addView(label(caption, 12f, color).apply {
                gravity = Gravity.CENTER
                setPadding(if (vertical) 0 else dp(6), if (vertical) dp(2) else 0, 0, 0)
            })
        }
        setOnClickListener { action() }
        buttons.add(this)
    }

    private fun row(parent: LinearLayout, height: Int = WRAP_CONTENT, color: Int = BAR) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(color)
        setPadding(dp(12), 0, dp(12), 0)
        parent.addView(this, MATCH_PARENT, height)
    }

    private fun divider(parent: LinearLayout) = parent.addView(View(this).apply { setBackgroundColor(LINE) }, MATCH_PARENT, dp(1))

    private fun spacer(parent: LinearLayout) = parent.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

    private fun build() {
        window.statusBarColor = BAR
        window.navigationBarColor = BAR
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BAR) }
        root.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }

        // Top bar: brand, file, export.
        val top = row(root, dp(56))
        val brand = SpannableString("panel.").apply { setSpan(ForegroundColorSpan(ACCENT), 5, 6, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        top.addView(label("", 20f, TEXT).apply { text = brand; typeface = Typeface.DEFAULT_BOLD })
        fileName = label("No page open", 12f, MUTED).apply {
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.MIDDLE
            setPadding(dp(16), 0, dp(8), 0)
        }
        top.addView(fileName, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        top.addView(button(R.drawable.ic_refresh_cw, null, "Check for updates") { updates() })
        lateinit var export: LinearLayout
        export = button(R.drawable.ic_arrow_down_to_line, "Export", "Export page", color = ON_ACCENT) { exportMenu(export) }
        export.background = pressable(shape(ACCENT))
        export.minimumHeight = dp(40)
        top.addView(export)
        divider(root)

        // Undo, redo, compare.
        val tools = row(root, dp(48))
        tools.addView(button(R.drawable.ic_undo_2, null, "Undo") { step(undoSteps, redoSteps) { it.undo() } })
        tools.addView(button(R.drawable.ic_redo_2, null, "Redo") { step(redoSteps, undoSteps) { it.redo() } })
        spacer(tools)
        val compare = button(R.drawable.ic_eye, "Hold to compare", "Hold to see the original page") {}
        compare.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.showOriginal = original
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.showOriginal = null
            }
            false
        }
        tools.addView(compare)
        divider(root)

        // Canvas.
        val badges = row(root, color = CANVAS)
        badges.setPadding(dp(12), dp(6), dp(12), dp(6))
        badge = label("ORIGINAL PAGE", 10f, MUTED).apply {
            typeface = Typeface.DEFAULT_BOLD
            background = shape(BAR, LINE)
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        badges.addView(badge)
        // A fixed height, so a longer message never resizes the page and resets the zoom.
        status = label("Open a manga page to start.", 12f, TEXT).apply { setLines(2); setPadding(dp(10), 0, 0, 0) }
        badges.addView(status, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        view = PageView(this)
        view.setBackgroundColor(CANVAS)
        view.onStroke = ::stroke
        view.onZoom = { zoomLabel.text = "$it%" }
        root.addView(view, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        divider(root)

        // Brush modes and size.
        val modes = row(root)
        modes.setPadding(dp(8), dp(8), dp(8), 0)
        listOf(
            "Smart" to R.drawable.ic_wand_sparkles,
            "Outline" to R.drawable.ic_crop,
            "Plain" to R.drawable.ic_sliders_horizontal,
            "Erase" to R.drawable.ic_eraser,
        ).forEachIndexed { i, (name, res) ->
            val b = button(res, name, "$name brush", vertical = true) { selectMode(i) }
            b.minimumHeight = dp(54)
            modeButtons.add(b)
            modes.addView(b, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        selectMode(0)

        val sizeRow = row(root, dp(48))
        sizeRow.addView(label("Size", 12f, MUTED))
        val sizeValue = label("24 px", 12f, TEXT).apply { gravity = Gravity.END; typeface = Typeface.MONOSPACE; minWidth = dp(48) }
        val size = SeekBar(this).apply {
            max = 76
            progress = 20
            contentDescription = "Brush size"
            progressTintList = ColorStateList.valueOf(ACCENT)
            thumbTintList = ColorStateList.valueOf(ACCENT)
        }
        size.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) {
                view.brushDp = 4f + p
                sizeValue.text = "${4 + p} px"
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        sizeRow.addView(size, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        sizeRow.addView(sizeValue)
        divider(root)

        // Page info and zoom.
        val info = row(root, dp(48))
        fileSize = label("", 11f, MUTED)
        info.addView(fileSize, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        info.addView(button(R.drawable.ic_minus, null, "Zoom out") { view.zoomBy(0.8f) })
        zoomLabel = label("100%", 12f, TEXT).apply {
            gravity = Gravity.CENTER
            minWidth = dp(56)
            minHeight = dp(48)
            contentDescription = "Fit page to screen"
            setOnClickListener { view.fit() }
        }
        info.addView(zoomLabel)
        info.addView(button(R.drawable.ic_plus, null, "Zoom in") { view.zoomBy(1.25f) })
        divider(root)

        // Bottom bar.
        val bottom = row(root, dp(68))
        bottom.addView(button(R.drawable.ic_image_plus, "Open", "Open a page", vertical = true) { confirmDiscard { pick() } })
        bottom.addView(button(R.drawable.ic_undo_2, "Undo", "Undo", vertical = true) { step(undoSteps, redoSteps) { it.undo() } })
        spacer(bottom)
        redrawButton = button(R.drawable.ic_wand_sparkles, "Redraw  →", "Redraw marked areas", color = ON_ACCENT) { redraw() }
        bottom.addView(redrawButton, LinearLayout.LayoutParams(dp(170), dp(48)))
        styleRedraw()
        setContentView(root)
    }

    private fun selectMode(index: Int) {
        mode = index
        modeButtons.forEachIndexed { i, b ->
            val on = i == index
            b.background = pressable(shape(if (on) SELECTED else Color.TRANSPARENT, if (on) SELECTED_LINE else Color.TRANSPARENT))
            val color = if (on) ACCENT else MUTED
            (b.getChildAt(0) as ImageView).imageTintList = ColorStateList.valueOf(color)
            (b.getChildAt(1) as TextView).setTextColor(color)
            b.isSelected = on
        }
    }

    /** Grey until something is marked. It stays tappable, so it can say what is missing. */
    private fun styleRedraw() {
        val ready = mask.any { it }
        redrawButton.background = pressable(shape(if (ready) ACCENT else LINE))
        val color = if (ready) ON_ACCENT else MUTED
        (redrawButton.getChildAt(0) as ImageView).imageTintList = ColorStateList.valueOf(color)
        (redrawButton.getChildAt(1) as TextView).setTextColor(color)
    }

    private fun showMask() {
        view.setMask(mask)
        styleRedraw()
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
        buttons.forEach { it.isEnabled = !value; it.alpha = if (value) 0.45f else 1f }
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

    private fun displayName(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "page"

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
        Triple(Img(bitmap.width, bitmap.height, px), bitmap, displayName(uri))
    }) { (page, bitmap, name) ->
        img = page
        original = bitmap.copy(Bitmap.Config.ARGB_8888, false)
        mask = BooleanArray(page.w * page.h)
        textMask = null
        undoSteps.clear()
        redoSteps.clear()
        redraws = 0
        dirty = false
        view.setPage(bitmap)
        styleRedraw()
        fileName.text = name
        fileSize.text = "${page.w} × ${page.h} px"
        badge.text = "ORIGINAL PAGE"
        status.text = "Swipe over the lettering, then tap Redraw."
    }

    private fun stroke(swipe: BooleanArray) {
        val page = img ?: return
        val before = mask
        val chosen = mode
        if (chosen >= 2) {
            mark(before, swipe, erase = chosen == 3)
            return
        }
        work(if (chosen == 0) "Finding the lettering…" else "Finding the outlines…", {
            if (chosen == 1) snapOutline(page, swipe)
            else snapText(swipe, textMask ?: engine.textMask(page).also { textMask = it }, page.w, page.h)
        }) { found ->
            if (found.none { it }) status.text = "Nothing found there. Try Outline or Plain."
            else mark(before, found, erase = false)
        }
    }

    private fun mark(before: BooleanArray, change: BooleanArray, erase: Boolean) {
        val after = BooleanArray(before.size) { if (erase) before[it] && !change[it] else before[it] || change[it] }
        mask = after
        showMask()
        remember(Step(undo = { mask = before; showMask() }, redo = { mask = after; showMask() }))
    }

    private fun remember(step: Step) {
        undoSteps.addLast(step)
        if (undoSteps.size > 12) undoSteps.removeFirst()
        redoSteps.clear()
    }

    private fun step(from: ArrayDeque<Step>, to: ArrayDeque<Step>, run: (Step) -> Unit) {
        val next = from.removeLastOrNull() ?: return
        run(next)
        to.addLast(next)
    }

    private fun redraw() {
        val page = img
        if (page == null || mask.none { it }) {
            status.text = if (page == null) "Open a page first." else "Swipe over the lettering first."
            return
        }
        val marked = mask
        val where = marked.indices.filter { marked[it] }.toIntArray()
        val old = IntArray(where.size) { page.px[where[it]] }
        work("Redrawing…", { engine.redraw(page, marked, progress("Redrawing, part")) }) {
            val new = IntArray(where.size) { page.px[where[it]] }
            fun apply(pixels: IntArray, newMask: BooleanArray, count: Int) {
                for (k in where.indices) page.px[where[k]] = pixels[k]
                mask = newMask
                redraws += count
                dirty = true
                view.bitmap?.setPixels(page.px, 0, page.w, 0, 0, page.w, page.h)
                badge.text = if (redraws > 0) "REDRAWN" else "ORIGINAL PAGE"
                showMask()
            }
            val cleared = BooleanArray(marked.size)
            apply(new, cleared, 1)
            remember(Step(undo = { apply(old, marked, -1) }, redo = { apply(new, cleared, 1) }))
            status.text = "Done. Hold to compare, or swipe leftovers and redraw again."
        }
    }

    // Opening the browser keeps the app free of internet permission: pages never leave the phone.
    private fun updates() {
        AlertDialog.Builder(this)
            .setMessage("You have Panel ${BuildConfig.VERSION_NAME}, build ${BuildConfig.VERSION_CODE}.\n\nIf the download page shows a higher build, tap panel.apk there and install it over this app.")
            .setPositiveButton("Open download page") { _, _ ->
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(LATEST))) }
                    .onFailure { status.text = "No browser found." }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun exportMenu(anchor: View) {
        if (img == null) {
            status.text = "Open a page first."
            return
        }
        PopupMenu(this, anchor).apply {
            menu.add(0, 0, 0, "PNG, original size")
            menu.add(0, 1, 1, "PNG, 2× upscale")
            setOnMenuItemClickListener { save(it.itemId == 1); true }
            show()
        }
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
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Panel")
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
            Toast.makeText(this, "Saved to Pictures/Panel", Toast.LENGTH_LONG).show()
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
