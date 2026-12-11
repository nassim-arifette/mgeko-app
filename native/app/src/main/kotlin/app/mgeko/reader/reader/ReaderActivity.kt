package app.mgeko.reader.reader

import app.mgeko.reader.openSite
import app.mgeko.reader.site.HttpError
import app.mgeko.reader.ui.CommentsScreen
import app.mgeko.reader.ui.MgekoTheme
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.net.Uri
import app.mgeko.reader.MainActivity
import app.mgeko.reader.site.REACTIONS
import app.mgeko.reader.site.Reactions
import app.mgeko.reader.site.after
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import app.mgeko.reader.App
import app.mgeko.reader.data.HistoryEntry
import app.mgeko.reader.site.ChapterData
import app.mgeko.reader.site.neighbours
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The reader is plain Views, not Compose: a RecyclerView (vertical) or a ViewPager2 (paged) recycles a handful of page views,
 * and each page decodes its image file by region.
 */
class ReaderActivity : ComponentActivity() {
    private val app get() = application as App
    private lateinit var root: FrameLayout
    private lateinit var bars: View
    private lateinit var title: TextView
    private lateinit var subtitle: TextView
    private lateinit var modeLabel: TextView
    private lateinit var prevBig: TextView
    private lateinit var counter: TextView
    private lateinit var slider: android.widget.SeekBar
    private var pages: PageAdapter? = null
    private lateinit var zoomLabel: TextView
    private lateinit var prev: TextView
    private lateinit var next: TextView
    private var content: View? = null
    private var chapter: ChapterData? = null
    private var position = 0
    private var loading: Job? = null
    private var pendingRetry: (() -> Unit)? = null
    @android.annotation.SuppressLint("InvalidFragmentVersionForActivityResult")
    private val browserLauncher = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) {
        app.retryPausedLibrary()
        val retry = pendingRetry
        pendingRetry = null
        retry?.invoke()
    }
    private var cover = ""
    private var finished: String? = null
    private lateinit var endPanel: LinearLayout
    private lateinit var endComments: androidx.compose.ui.platform.ComposeView
    private lateinit var nextBig: TextView
    private lateinit var caughtUp: TextView
    private var resumed = false
    private var reactions = Reactions()
    private val reactionLabels = HashMap<String, TextView>()

    private val store by lazy { PageStore(app.client, File(cacheDir, "pages"), app.downloads::folder) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        setContentView(root)
        buildBars()
        if (app.prefs.settings.value.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        cover = intent.getStringExtra(EXTRA_COVER).orEmpty()
        resumed = savedInstanceState != null
        position = savedInstanceState?.getInt("page") ?: intent.getIntExtra(EXTRA_PAGE, 0)
        open(savedInstanceState?.getString("chapter") ?: intent.getStringExtra(EXTRA_CHAPTER)!!)
    }

    override fun onDestroy() {
        store.close()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("chapter", requestedChapter)
        outState.putInt("page", position)
    }

    private fun label(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 15f
        setPadding(40, 32, 40, 32)
        setOnClickListener { onClick() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun round(color: Int, radius: Int) = android.graphics.drawable.GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    private fun scrim(from: Int, to: Int) = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(from, to))

    private fun pill(text: String, onClick: () -> Unit) = label(text, onClick).apply {
        textSize = 13f
        isSingleLine = true
        background = round(0x22FFFFFF, 18)
        setPadding(dp(14), dp(9), dp(14), dp(9))
    }

    /** A white 24x24 icon drawn from its path, in a round touch target. */
    private fun icon(path: String, description: String, size: Int = 48, onClick: () -> Unit) = android.widget.ImageView(this).apply {
        val shape = androidx.core.graphics.PathParser.createPathFromPathData(path)
        setImageDrawable(object : android.graphics.drawable.Drawable() {
            private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            override fun draw(canvas: android.graphics.Canvas) {
                val k = bounds.width() / 24f
                canvas.save()
                canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
                canvas.scale(k, k)
                canvas.drawPath(shape, paint)
                canvas.restore()
            }
            override fun setAlpha(alpha: Int) { paint.alpha = alpha }
            override fun setColorFilter(filter: android.graphics.ColorFilter?) { paint.colorFilter = filter }
            @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
            override fun getIntrinsicWidth() = dp(22)
            override fun getIntrinsicHeight() = dp(22)
        })
        scaleType = android.widget.ImageView.ScaleType.CENTER
        contentDescription = description
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        val out = android.util.TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, out, true)
        setBackgroundResource(out.resourceId)
        setOnClickListener { onClick() }
    }

    private fun buildBars() {
        val openSeries = {
            chapter?.let { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("mgeko://manga/" + Uri.encode(it.mangaSlug)), this@ReaderActivity, MainActivity::class.java)) }
            Unit
        }
        title = label("", openSeries).apply { setPadding(0, 0, 0, 0); textSize = 16f; setTypeface(typeface, android.graphics.Typeface.BOLD); isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }
        subtitle = label("", openSeries).apply { setPadding(0, dp(2), 0, 0); textSize = 12f; alpha = 0.7f; isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }
        counter = label("") {}.apply { textSize = 13f; gravity = Gravity.CENTER; setPadding(dp(4), 0, dp(4), 0); isSingleLine = true }
        prev = pill("‹ Prev") { chapter?.prev?.let(::switchTo) }
        next = pill("Next ›") { chapter?.next?.let(::switchTo) }
        modeLabel = pill("Mode") { cycleMode() }
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = scrim(0xE6000000.toInt(), 0x00000000)
            addView(icon(BACK, "Back") { finish() })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(title)
                addView(subtitle)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(modeLabel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8); marginEnd = dp(12) })
        }
        slider = android.widget.SeekBar(this).apply {
            val pink = android.content.res.ColorStateList.valueOf(0xFFFF4D8D.toInt())
            progressTintList = pink
            thumbTintList = pink
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x66FFFFFF)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: android.widget.SeekBar, p: Int, fromUser: Boolean) {
                    if (fromUser) jump(p)
                }
                override fun onStartTrackingTouch(bar: android.widget.SeekBar) {}
                override fun onStopTrackingTouch(bar: android.widget.SeekBar) {}
            })
        }
        zoomLabel = label("100%") { zoomBy(null) }.apply { textSize = 13f; gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(10)); minWidth = dp(40) }
        // First row: start of the chapter, the page slider, end of the chapter.
        val seek = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(icon(TO_TOP, "Go to the start of the chapter") { jump(0) })
            addView(slider, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(icon(TO_END, "Go to the end of the chapter") { jump(Int.MAX_VALUE) })
        }
        val nav = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), dp(4))
            addView(prev)
            addView(counter, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            // Zoom: − and +, and a tap on the percentage puts it back to 100%.
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = round(0x22FFFFFF, 18)
                addView(icon(MINUS, "Zoom out", 36) { zoomBy(-0.1f) })
                addView(zoomLabel)
                addView(icon(PLUS, "Zoom in", 36) { zoomBy(0.1f) })
            })
            addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
            addView(next)
        }
        // Shown only at the end of the chapter: reactions, comments, and where to go next.
        caughtUp = label("You’re all caught up! No next chapter yet.") {}.apply { gravity = Gravity.CENTER; alpha = 0.7f }
        nextBig = label("Next chapter ›") { chapter?.next?.let(::switchTo) }.apply {
            gravity = Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(40, 24, 40, 24)
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFFFF4F79.toInt(), 0xFF8B5CFF.toInt())).apply { cornerRadius = 40f }
        }
        endPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(32, 16, 32, 8)
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER
                for ((kind, emoji) in REACTIONS) addView(label(emoji) { react(kind) }.also { reactionLabels[kind] = it }.apply { gravity = Gravity.CENTER; setPadding(0, 28, 0, 28) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
            addView(nextBig)
            addView(caughtUp)
            addView(LinearLayout(context).apply {
                val cell = { v: TextView -> addView(v.apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
                prevBig = label("‹ Previous") { chapter?.prev?.let(::switchTo) }
                cell(prevBig)
                cell(label("Back to series") {
                    chapter?.let { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("mgeko://manga/" + Uri.encode(it.mangaSlug)), this@ReaderActivity, MainActivity::class.java)) }
                    finish()
                })
            })
            // The chapter's comments, right under the last page as on the site.
            addView(label("Chapter comments") {}.apply { setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(0, 24, 0, 8) })
            endComments = androidx.compose.ui.platform.ComposeView(context)
            addView(endComments)
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(0xF21A1A1E.toInt(), 22)
            setPadding(dp(4), dp(4), dp(4), dp(6))
            isClickable = true
            addView(seek)
            addView(nav)
        }
        val bottom = FrameLayout(this).apply {
            background = scrim(0x00000000, 0xCC000000.toInt())
            addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(10), dp(28), dp(10), dp(10)) })
        }
        bars = FrameLayout(this).apply {
            addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
            addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        }
        ViewCompat.setOnApplyWindowInsetsListener(bars) { _, insets ->
            val b = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            top.setPadding(b.left, b.top + dp(4), b.right, dp(28))
            bottom.setPadding(b.left, 0, b.right, b.bottom)
            insets
        }
        root.addView(bars)
        showBars(false)
    }

    private fun renderReactions() {
        for ((kind, emoji) in REACTIONS) reactionLabels[kind]?.apply {
            text = "$emoji ${reactions.counts[kind] ?: 0}"
            alpha = if (reactions.selected == null || reactions.selected == kind) 1f else 0.5f
        }
    }

    private fun loadReactions(c: ChapterData) {
        reactions = Reactions()
        renderReactions()
        val num = c.numericId ?: return
        lifecycleScope.launch {
            val r = runCatching { app.comments.reactions(num) }.getOrNull() ?: return@launch
            if (chapter?.id == c.id) { reactions = r; renderReactions() }
        }
    }

    private fun react(kind: String) {
        val c = chapter ?: return
        val num = c.numericId ?: return
        val before = reactions
        val wanted = if (before.selected == kind) null else kind
        reactions = before.after(wanted)
        renderReactions()
        lifecycleScope.launch {
            try {
                app.comments.react(num, wanted)
            } catch (e: Exception) {
                if (chapter?.id == c.id) { reactions = before; renderReactions() }
                Toast.makeText(this@ReaderActivity, e.message ?: "Could not react.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showBars(show: Boolean) {
        bars.visibility = if (show) View.VISIBLE else View.GONE
        val c = WindowCompat.getInsetsController(window, root)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (show) c.show(WindowInsetsCompat.Type.systemBars()) else c.hide(WindowInsetsCompat.Type.systemBars())
    }

    private var tapX = 0f
    private var tapY = 0f

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) { tapX = ev.x; tapY = ev.y }
        return super.dispatchTouchEvent(ev)
    }

    /**
     * A tap on a page. Paged: the sides turn the page, following the reading direction. Vertical: the top and
     * bottom quarters scroll by most of a screen. The middle shows or hides the bars.
     */
    private fun toggleBars() {
        val hidden = bars.visibility != View.VISIBLE
        when (val v = content) {
            is ViewPager2 -> {
                val x = tapX / root.width.coerceAtLeast(1)
                if (hidden && (x <= 0.3f || x >= 0.7f)) {
                    val forward = (x >= 0.7f) != (v.layoutDirection == View.LAYOUT_DIRECTION_RTL)
                    val to = v.currentItem + if (forward) 1 else -1
                    if (to in 0 until (v.adapter?.itemCount ?: 0)) v.setCurrentItem(to, true)
                    return
                }
            }
            is ZoomFrame -> {
                val y = tapY / root.height.coerceAtLeast(1)
                if (hidden && (y < 0.25f || y > 0.75f)) {
                    v.list.smoothScrollBy(0, ((if (y < 0.25f) -0.8f else 0.8f) * root.height / v.scale).toInt())
                    return
                }
            }
        }
        showBars(hidden)
    }

    private fun switchTo(id: String) {
        showBars(false)
        saveProgress()
        position = 0
        open(id)
    }

    private fun cycleMode() {
        val modes = listOf("vertical" to "Vertical scroll", "paged-ltr" to "Page by page · left to right", "paged-rtl" to "Page by page · right to left")
        val now = modes.indexOfFirst { it.first == app.prefs.settings.value.readerMode }
        val pad = (20 * resources.displayMetrics.density).toInt()
        lateinit var dialog: android.app.AlertDialog
        val group = android.widget.RadioGroup(this).apply {
            modes.forEachIndexed { i, m -> addView(android.widget.RadioButton(context).apply { id = i + 1; text = m.second; textSize = 16f; setPadding(pad / 2, pad / 2, 0, pad / 2) }) }
            check(now + 1)
            setOnCheckedChangeListener { _, id ->
                dialog.dismiss()
                if (id - 1 != now) lifecycleScope.launch {
                    app.prefs.update { it.copy(readerMode = modes[id - 1].first) }
                    chapter?.let(::show)
                }
            }
        }
        // Zoom: the same − / + / reset as the bottom bar; kept for the next chapters, one value per mode.
        val percent = TextView(this).apply { text = zoomLabel.text; textSize = 16f; gravity = Gravity.CENTER; minWidth = pad * 3 }
        val step = { by: Float? -> zoomBy(by); percent.text = zoomLabel.text }
        val button = { t: String, by: Float? -> android.widget.Button(this, null, android.R.attr.borderlessButtonStyle).apply { text = t; textSize = 16f; isAllCaps = false; maxLines = 1; minWidth = 0; minimumWidth = 0; setOnClickListener { step(by) } } }
        val zoom = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(button("−", -0.1f)); addView(percent); addView(button("+", 0.1f)); addView(button("Reset", null))
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(group)
            addView(TextView(context).apply { text = "Zoom"; textSize = 14f; alpha = 0.7f; setPadding(0, pad, 0, 0) })
            addView(zoom)
        }
        dialog = android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Reading options")
            .setView(body)
            .setPositiveButton("Done", null)
            .show()
    }

    private fun message(text: String?, sitePath: String? = null, retry: (() -> Unit)? = null) {
        content?.let(root::removeView)
        content = when {
            text == null -> ProgressBar(this)
            retry != null && sitePath != null -> LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                addView(label("$text\n\nTap to retry.") { retry() }.apply { gravity = Gravity.CENTER })
                addView(pill("Open in browser") {
                    pendingRetry = retry
                    browserLauncher.openSite(this@ReaderActivity, sitePath)
                }.apply { background = round(0xFFFF4D8D.toInt(), 20) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            }
            else -> label(if (retry != null) "$text\n\nTap to retry." else text) { retry?.invoke() }.apply { gravity = Gravity.CENTER }
        }
        root.addView(content, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    private var requestedChapter: String? = null

    private fun open(id: String) {
        requestedChapter = id
        loading?.cancel()
        message(null)
        loading = lifecycleScope.launch {
            try {
                val loaded = app.downloads.saved(id) ?: app.site.chapter(id)
                // Previous / next follow the chapter numbers, not the site's links, which follow upload order.
                val around = runCatching { neighbours(app.site.manga(loaded.mangaSlug).chapters, id) }.getOrNull()
                val c = if (around != null) loaded.copy(prev = around.first, next = around.second) else loaded
                if (c.pages.isEmpty()) return@launch message("This chapter has no pages.")
                chapter = c
                show(c)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val path = if (e is HttpError && e.challenge) "/reader/en/${android.net.Uri.encode(id)}/" else null
                message(e.message ?: "Could not load the chapter.", path) { open(id) }
            }
        }
    }

    private fun show(c: ChapterData) {
        loadReactions(c)
        content?.let(root::removeView)
        val s = app.prefs.settings.value
        val paged = s.readerMode != "vertical"
        position = position.coerceIn(0, c.pages.size - 1)
        val gap = if (s.readerGap && !paged) (8 * resources.displayMetrics.density).toInt() else 0
        // The end panel is the item after the last page: a screen of its own in paged mode, under the last page otherwise.
        (endPanel.parent as? ViewGroup)?.removeView(endPanel)
        endPanel.apply { scaleX = 1f; scaleY = 1f; translationX = 0f }
        endPanel.setPadding(32, if (paged) (56 * resources.displayMetrics.density).toInt() else 16, 32, 8)
        endComments.layoutParams = if (paged) LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f) else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        endComments.setContent {
            // The reader is always dark, whatever the theme of the app.
            MgekoTheme("dark") {
                androidx.compose.material3.Surface(color = androidx.compose.ui.graphics.Color.Black, contentColor = androidx.compose.ui.graphics.Color.White) { androidx.compose.runtime.key(c.id) { CommentsScreen(app, c.id, composerFirst = true, embedded = !paged) } }
            }
        }
        val adapter = PageAdapter(lifecycleScope, store, c.id, c.pages, paged, gap, ::toggleBars, s.pagedZoom, ::zoomed, endPanel)
        pages = adapter
        content = if (paged) ViewPager2(this).apply {
            layoutDirection = if (s.readerMode == "paged-rtl") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            this.adapter = adapter
            offscreenPageLimit = 1
            setCurrentItem(position, false)
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(p: Int) {
                    moved(p, adapter)
                }
            })
        } else ZoomFrame(this, RecyclerView(this).apply {
            val lm = LinearLayoutManager(context)
            layoutManager = lm
            setHasFixedSize(true)
            itemAnimator = null
            // No extra hidden views are kept bound: a page leaving the screen frees its tiles at once.
            setItemViewCacheSize(0)
            this.adapter = adapter
            lm.scrollToPositionWithOffset(position, 0)
            // A page is as tall as the list's width makes it: after a rotation every page is sized again, and the one being read stays in place.
            addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ ->
                if (r - l != or - ol && or - ol > 0) {
                    val at = position
                    post {
                        adapter.notifyItemRangeChanged(0, c.pages.size)
                        lm.scrollToPositionWithOffset(at, 0)
                    }
                }
            }
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                    // The page under the middle of the screen is the one being read.
                    val child = rv.findChildViewUnder(rv.width / 2f, rv.height / 2f) ?: return
                    val p = rv.getChildAdapterPosition(child)
                    if (p != RecyclerView.NO_POSITION && p != position) moved(p, adapter)
                }
            })
        }, ::toggleBars, ::zoomed).apply {
            footer = endPanel
            footerScroller = if (paged) endComments else null
            zoomTo(s.readerZoom)
        }
        zoomLabel.text = "${Math.round((if (paged) s.pagedZoom else s.readerZoom) * 100)}%"
        root.addView(content, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        title.text = c.mangaTitle
        subtitle.text = c.name
        modeLabel.text = when (s.readerMode) { "paged-ltr" -> "Paged"; "paged-rtl" -> "Paged · RTL"; else -> "Vertical" }
        prevBig.visibility = if (c.prev != null) View.VISIBLE else View.GONE
        prev.alpha = if (c.prev != null) 1f else 0.3f
        next.alpha = if (c.next != null) 1f else 0.3f
        nextBig.visibility = if (c.next != null) View.VISIBLE else View.GONE
        caughtUp.visibility = if (c.next != null) View.GONE else View.VISIBLE
        if (!resumed) {
            resumed = true
            if (position > 0) Toast.makeText(this, "Resumed at page ${position + 1}", Toast.LENGTH_SHORT).show()
        }
        moved(position, adapter)
    }

    /** Remembers the zoom for the next pages and chapters, separately for the vertical and the paged reader. */
    private fun zoomed(z: Float) {
        zoomLabel.text = "${Math.round(z * 100)}%"
        val paged = content is ViewPager2
        app.scope.launch { app.prefs.update { if (paged) it.copy(pagedZoom = z) else it.copy(readerZoom = z) } }
    }

    private fun zoomBy(step: Float?) {
        val frame = content as? ZoomFrame
        val adapter = pages
        if (frame != null) {
            frame.zoomTo(if (step == null) 1f else Math.round((frame.scale + step) * 10) / 10f)
            zoomed(frame.scale)
        } else if (adapter != null) {
            adapter.zoomTo(if (step == null) 1f else Math.round((adapter.zoom + step * 2.5f) * 10) / 10f)
            zoomed(adapter.zoom)
        }
    }

    /** Goes to a page chosen on the slider, or to the start or the end of the chapter. */
    private fun jump(page: Int) {
        // Past the last page is the end panel.
        val p = page.coerceIn(0, (pages?.itemCount ?: 1) - 1)
        when (val v = content) {
            is ViewPager2 -> v.setCurrentItem(p, false)
            is ZoomFrame -> { v.list.stopScroll(); (v.list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(p, 0) }
            else -> {}
        }
    }

    private fun moved(at: Int, adapter: PageAdapter) {
        val c = chapter ?: return
        // The end panel comes after the last page and counts as it.
        val p = at.coerceAtMost(c.pages.size - 1)
        position = p
        slider.max = c.pages.size - 1
        if (slider.progress != p) slider.progress = p
        counter.text = "${p + 1}/${c.pages.size}"
        adapter.preload(p)
        if (p >= c.pages.size - 2 && finished != c.id) {
            finished = c.id
            app.scope.launch {
                app.repo.finished(c.mangaSlug, c.id)
                if (app.trackerSync.state.value.accounts.isNotEmpty()) runCatching { app.trackerSync.sync(listOf(c.mangaSlug)).errors.forEach { app.log.add("trackers.sync", java.io.IOException(it)) } }.onFailure { app.log.add("trackers.sync", it) }
            }
            // The next chapter's page list is fetched ahead so "Next" opens without a wait.
            c.next?.let { id -> lifecycleScope.launch { runCatching { app.downloads.saved(id) ?: app.site.chapter(id) } } }
        }
        // Keeps "Continue" current even if the app is killed without onStop.
        if (p % 5 == 0) saveProgress()
    }

    private fun saveProgress() {
        val c = chapter ?: return
        val e = HistoryEntry(c.mangaSlug, c.mangaTitle, cover, c.id, c.name, position, c.pages.size, System.currentTimeMillis())
        app.scope.launch {
            withContext(NonCancellable) {
                // Opened without a cover (from Downloads, a notification): keep the one already known for the series.
                val known = if (e.cover.isNotEmpty()) e.cover else app.db.history().get(e.slug)?.cover?.ifEmpty { null } ?: app.db.library().get(e.slug)?.cover.orEmpty()
                app.db.history().put(e.copy(cover = known))
            }
        }
    }

    override fun onStop() {
        super.onStop()
        saveProgress()
        app.scope.launch { store.trim() }
    }

    companion object {
        private const val BACK = "M20,11H7.83l5.59,-5.59L12,4l-8,8 8,8 1.41,-1.41L7.83,13H20v-2z"
        private const val TO_TOP = "M8,11h3v10h2V11h3l-4,-4 -4,4zM4,3v2h16V3H4z"
        private const val TO_END = "M16,13h-3V3h-2v10H8l4,4 4,-4zM4,19v2h16v-2H4z"
        private const val MINUS = "M19,13H5v-2h14v2z"
        private const val PLUS = "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z"
        private const val EXTRA_CHAPTER = "chapter"
        private const val EXTRA_PAGE = "page"
        private const val EXTRA_COVER = "cover"

        fun intent(context: Context, chapterId: String, page: Int = 0, cover: String = ""): Intent =
            Intent(context, ReaderActivity::class.java).putExtra(EXTRA_CHAPTER, chapterId).putExtra(EXTRA_PAGE, page).putExtra(EXTRA_COVER, cover)
    }
}
