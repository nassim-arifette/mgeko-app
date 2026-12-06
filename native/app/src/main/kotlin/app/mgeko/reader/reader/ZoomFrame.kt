package app.mgeko.reader.reader

import android.annotation.SuppressLint
import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.recyclerview.widget.RecyclerView

/**
 * Pinch zoom for the vertical reader: the whole list is scaled, as in Mihon's webtoon viewer, so pages keep recycling.
 * At 1x touches go straight to the list; once zoomed this frame pans, scrolls and flings the list itself.
 */
@SuppressLint("ViewConstructor")
class ZoomFrame(context: Context, val list: RecyclerView, private val onTap: () -> Unit, private val onZoom: (Float) -> Unit = {}) : FrameLayout(context) {
    var scale = 1f
        private set
    private var owning = false

    /** The end-of-chapter block, an item of the list that keeps its normal size whatever the zoom. */
    var footer: View? = null
    /** The part of [footer] that scrolls by itself: a drag started elsewhere on the footer scrolls the list. */
    var footerScroller: View? = null
    private var onFooter = false
    private var footerDrag = false
    private var speed: android.view.VelocityTracker? = null
    private var downY = 0f
    private var lastY = 0f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val spot = IntArray(2)
    private val here = IntArray(2)

    init {
        clipChildren = false
        list.clipChildren = false
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        list.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view: View) {
                if (view is FooterBox) place(scale, list.translationX, list.translationY)
            }

            override fun onChildViewDetachedFromWindow(view: View) = Unit
        })
        list.pivotX = 0f
        list.pivotY = 0f
    }

    private fun place(s: Float, tx: Float, ty: Float) {
        scale = s
        list.scaleX = s
        list.scaleY = s
        // Below 1x the pages are narrower and centred, and the list is made taller so it still fills the screen.
        val h = if (s < 1f && height > 0) (height / s).toInt() else LayoutParams.MATCH_PARENT
        if (list.layoutParams.height != h) list.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, h)
        list.translationX = if (s < 1f) width * (1 - s) / 2 else tx.coerceIn(width * (1 - s), 0f)
        list.translationY = if (s < 1f) 0f else ty.coerceIn(height * (1 - s), 0f)
        footer?.let { f ->
            // The opposite of the list's zoom and sideways shift, so the block fills the screen width at 1x.
            f.pivotX = 0f
            f.pivotY = 0f
            f.scaleX = 1 / s
            f.scaleY = 1 / s
            f.translationX = -list.translationX / s
            (f.parent as? FooterBox)?.zoom = s
        }
    }

    /** Where a view of the footer is on this frame, when the touch at (x, y) is on it. */
    private fun hits(v: View?, x: Float, y: Float): Boolean {
        if (v == null || !v.isAttachedToWindow || footer?.parent !is FooterBox) return false
        v.getLocationInWindow(spot)
        getLocationInWindow(here)
        val left = spot[0] - here[0]
        val top = spot[1] - here[1]
        return x >= left && x < left + v.width && y >= top && y < top + v.height
    }

    /** A touch on the zoomed footer goes straight to it, at its real place on the screen. */
    private fun toFooter(ev: MotionEvent, action: Int = ev.action) {
        val f = footer ?: return
        f.getLocationInWindow(spot)
        getLocationInWindow(here)
        val e = MotionEvent.obtain(ev)
        e.action = action
        e.offsetLocation((here[0] - spot[0]).toFloat(), (here[1] - spot[1]).toFloat())
        f.dispatchTouchEvent(e)
        e.recycle()
    }

    private fun footerTouch(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                footerDrag = false
                speed?.recycle()
                speed = android.view.VelocityTracker.obtain().also { it.addMovement(ev) }
                downY = ev.y
                lastY = ev.y
                list.stopScroll()
                toFooter(ev)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!footerDrag && !hits(footerScroller, ev.x, downY) && Math.abs(ev.y - downY) > slop) {
                    footerDrag = true
                    toFooter(ev, MotionEvent.ACTION_CANCEL)
                }
                speed?.addMovement(ev)
                if (footerDrag) list.scrollBy(0, ((lastY - ev.y) / scale).toInt()) else toFooter(ev)
                lastY = ev.y
            }
            else -> {
                if (!footerDrag) toFooter(ev)
                if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                    // The list keeps going after a quick drag, as it does on the pages.
                    if (footerDrag && ev.actionMasked == MotionEvent.ACTION_UP) speed?.let {
                        it.addMovement(ev)
                        it.computeCurrentVelocity(1000)
                        list.fling(0, (-it.yVelocity / scale).toInt())
                    }
                    speed?.recycle()
                    speed = null
                    onFooter = false
                }
            }
        }
        return true
    }

    /** Sets the zoom from the reader's buttons or the saved value, keeping the middle of the screen in place. */
    fun zoomTo(s: Float) {
        val to = s.coerceIn(MIN_SCALE, MAX_SCALE)
        val k = to / scale
        place(to, width / 2f - (width / 2f - list.translationX) * k, height / 2f - (height / 2f - list.translationY) * k)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        post { place(scale, list.translationX, list.translationY) }
    }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val s = (scale * d.scaleFactor).coerceIn(MIN_SCALE, MAX_SCALE)
            val k = s / scale
            // The point under the fingers stays under them.
            place(s, d.focusX - (d.focusX - list.translationX) * k, d.focusY - (d.focusY - list.translationY) * k)
            return true
        }

        override fun onScaleEnd(d: ScaleGestureDetector) = onZoom(scale)
    })

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (pinch.isInProgress) return false
            val wanted = list.translationY - dy
            place(scale, list.translationX - dx, wanted)
            // What the zoomed window cannot absorb scrolls the list.
            val rest = wanted - list.translationY
            if (rest != 0f) list.scrollBy(0, (-rest / scale).toInt())
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            list.fling(0, (-vy / scale).toInt())
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            // Zoomed in, the pages never see the touch: the tap is passed on to the one under the finger.
            val page = list.findChildViewUnder((e.x - list.translationX) / scale, (e.y - list.translationY) / scale)
            if (page == null || page is FooterBox || !page.performClick()) onTap()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            place(1f, 0f, 0f)
            onZoom(1f)
            return true
        }
    })

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) onFooter = scale != 1f && hits(footer, ev.x, ev.y)
        if (onFooter) return footerTouch(ev)
        pinch.onTouchEvent(ev)
        if (scale <= 1f && ev.pointerCount == 1 && !owning) return super.dispatchTouchEvent(ev)
        if (!owning) {
            owning = true
            // The list stops following the first finger.
            val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
            super.dispatchTouchEvent(cancel)
            cancel.recycle()
            list.stopScroll()
        }
        if (scale > 1f) gestures.onTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) owning = false
        return true
    }

    companion object {
        const val MIN_SCALE = 0.5f
        const val MAX_SCALE = 3f
    }
}

/** Holds the end-of-chapter block in the zoomed list: as tall as the block looks once the zoom is undone. */
@SuppressLint("ViewConstructor")
class FooterBox(context: Context) : FrameLayout(context) {
    var zoom = 1f
        set(v) {
            if (field != v) {
                field = v
                requestLayout()
            }
        }

    init {
        clipChildren = false
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val child = getChildAt(0) ?: return setMeasuredDimension(w, 0)
        child.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        setMeasuredDimension(w, Math.ceil((child.measuredHeight / zoom).toDouble()).toInt())
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        getChildAt(0)?.let { it.layout(0, 0, it.measuredWidth, it.measuredHeight) }
    }
}
