package app.mgeko.reader.reader

import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.davemorrissey.labs.subscaleview.ImageSource
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * One reader page per item, for both the vertical list and the pager. A page is a [SubsamplingScaleImageView]: it decodes the file
 * by region, at the sample size the screen needs, so a 800x20000 webtoon strip costs a few screen-sized tiles instead of one
 * 60 MB bitmap. Recycled items release their tiles, which bounds memory to the few pages around the viewport.
 */
class PageAdapter(
    private val scope: CoroutineScope,
    private val store: PageStore,
    private val chapterId: String,
    private val pages: List<String>,
    private val paged: Boolean,
    private val gap: Int,
    private val onTap: () -> Unit,
    /** Paged mode: zoom applied to every page (1 = whole page) and reported back when the reader pinches. */
    var zoom: Float = 1f,
    private val onZoom: (Float) -> Unit = {},
    /** Shown after the last page, as one more item: what comes at the end of the chapter. */
    private val footer: View? = null,
) : RecyclerView.Adapter<PageAdapter.Holder>() {
    /** Height/width of the pages measured so far, so an item recycled and bound again keeps its place without a jump. */
    private val ratios = FloatArray(pages.size)

    init {
        SubsamplingScaleImageView.setPreferredBitmapConfig(Bitmap.Config.RGB_565)
    }

    inner class Holder(val root: FrameLayout, val image: SubsamplingScaleImageView, val progress: ProgressBar, val error: TextView) : RecyclerView.ViewHolder(root) {
        var job: Job? = null
        /** Set while the page shows its error: a tap loads it again instead of reaching the reader. */
        var retry: (() -> Unit)? = null
        var reload: (() -> Unit)? = null
    }

    private val bound = HashSet<Holder>()

    private fun applyZoom(h: Holder) {
        if (!paged || !h.image.isReady) return
        val fit = h.image.minScale
        // Zoomed pages open at their top, where reading starts.
        if (zoom > 1.01f) h.image.setScaleAndCenter(fit * zoom, PointF(h.image.sWidth / 2f, 0f)) else h.image.resetScaleAndCenter()
    }

    /** Sets the zoom of the pages on screen and of those shown next. */
    fun zoomTo(z: Float) {
        zoom = z.coerceIn(1f, MAX_PAGED)
        bound.forEach(::applyZoom)
    }

    override fun getItemCount() = pages.size + if (footer != null) 1 else 0

    override fun getItemViewType(position: Int) = if (position >= pages.size) FOOTER else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val ctx = parent.context
        if (viewType == FOOTER) {
            val box = (if (paged) FrameLayout(ctx) else FooterBox(ctx)).apply {
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (paged) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            return Holder(box, SubsamplingScaleImageView(ctx), ProgressBar(ctx), TextView(ctx))
        }
        val image = SubsamplingScaleImageView(ctx).apply {
            if (paged) {
                setMinimumScaleType(SubsamplingScaleImageView.SCALE_TYPE_CENTER_INSIDE)
                setDoubleTapZoomDuration(200)
                maxScale = 4f
                setOnStateChangedListener(object : SubsamplingScaleImageView.OnStateChangedListener {
                    override fun onScaleChanged(newScale: Float, origin: Int) {
                        if (origin == SubsamplingScaleImageView.ORIGIN_ANIM || minScale <= 0f) return
                        zoom = (Math.round(newScale / minScale * 10) / 10f).coerceIn(1f, MAX_PAGED)
                        onZoom(zoom)
                    }

                    override fun onCenterChanged(newCenter: PointF?, origin: Int) {}
                })
            } else {
                // The list scrolls; the page itself only fills the width.
                setMinimumScaleType(SubsamplingScaleImageView.SCALE_TYPE_CENTER_CROP)
                isZoomEnabled = false
                isPanEnabled = false
                isQuickScaleEnabled = false
            }
            setMinimumTileDpi(160)
        }
        val progress = ProgressBar(ctx)
        val error = TextView(ctx).apply {
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
        }
        val root = FrameLayout(ctx).apply {
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (paged) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT)
            addView(image, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(progress, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            addView(error, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        // The image covers the whole page and takes the taps, so both it and the page answer them.
        return Holder(root, image, progress, error).also { h ->
            val click = View.OnClickListener { h.retry?.invoke() ?: onTap() }
            image.setOnClickListener(click)
            root.setOnClickListener(click)
            error.setOnClickListener(click)
        }
    }

    private fun size(h: Holder, position: Int, parentWidth: Int) {
        if (paged) return
        val ratio = ratios[position].takeIf { it > 0f } ?: PLACEHOLDER_RATIO
        val lp = h.root.layoutParams as RecyclerView.LayoutParams
        val height = (parentWidth * ratio).toInt().coerceAtLeast(1)
        lp.bottomMargin = gap
        if (lp.height != height) {
            lp.height = height
            h.root.layoutParams = lp
        }
    }

    override fun onBindViewHolder(h: Holder, position: Int) {
        if (position >= pages.size) {
            val f = footer ?: return
            if (f.parent !== h.root) {
                (f.parent as? ViewGroup)?.removeView(f)
                h.root.addView(f, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (paged) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            return
        }
        val width = (h.root.parent as? View)?.width?.takeIf { it > 0 } ?: h.root.resources.displayMetrics.widthPixels
        size(h, position, width)
        load(h, position, width)
    }

    private fun load(h: Holder, position: Int, width: Int) {
        bound += h
        h.job?.cancel()
        h.error.visibility = View.GONE
        h.progress.visibility = View.VISIBLE
        h.retry = null
        h.reload = null
        h.job = scope.launch {
            try {
                val page = store.get(chapterId, position, pages[position])
                ratios[position] = page.height.toFloat() / page.width
                if (h.bindingAdapterPosition != position) return@launch
                size(h, position, width)
                h.image.setOnImageEventListener(object : SubsamplingScaleImageView.DefaultOnImageEventListener() {
                    override fun onReady() {
                        h.progress.visibility = View.GONE
                        applyZoom(h)
                    }

                    override fun onImageLoadError(e: Exception) {
                        // A file that cannot be decoded is downloaded again on the next try.
                        store.forget(chapterId, position, pages[position])
                        fail(h, position, width)
                    }
                })
                h.image.setImage(ImageSource.uri(page.file.path).dimensions(page.width, page.height))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(h, position, width)
            }
        }
    }

    private fun fail(h: Holder, position: Int, width: Int) {
        if (h.bindingAdapterPosition != position) return
        h.progress.visibility = View.GONE
        h.error.text = "Page ${position + 1} could not be loaded.\nTap to retry."
        h.error.visibility = View.VISIBLE
        h.image.recycle()
        h.reload = { load(h, position, width) }
        // One tap loads every page that failed on screen, not only the one under the finger.
        h.retry = { for (o in bound.toList()) o.reload?.invoke() }
    }

    override fun onViewRecycled(h: Holder) {
        bound -= h
        h.job?.cancel()
        h.job = null
        h.retry = null
        h.reload = null
        h.image.recycle()
    }

    /** Fetches the files of the pages after `position` so they are on disk before they scroll in. */
    fun preload(position: Int, count: Int = 6) {
        for (i in position + 1..minOf(position + count, pages.size - 1)) scope.launch { runCatching { store.get(chapterId, i, pages[i], visible = false) } }
    }

    companion object {
        private const val PLACEHOLDER_RATIO = 1.4f
        private const val FOOTER = 1
        const val MAX_PAGED = 3f
    }
}
