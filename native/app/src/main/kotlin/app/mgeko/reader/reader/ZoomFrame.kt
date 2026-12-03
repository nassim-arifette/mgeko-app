package app.mgeko.reader.reader

import android.annotation.SuppressLint
import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.FrameLayout
import androidx.recyclerview.widget.RecyclerView

/**
 * Pinch zoom for the vertical reader: the whole list is scaled, as in Mihon's webtoon viewer, so pages keep recycling.
 * At 1x touches go straight to the list; once zoomed this frame pans, scrolls and flings the list itself.
 */
@SuppressLint("ViewConstructor")
class ZoomFrame(context: Context, private val list: RecyclerView, private val onTap: () -> Unit) : FrameLayout(context) {
    private var scale = 1f
    private var owning = false

    init {
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        list.pivotX = 0f
        list.pivotY = 0f
    }

    private fun place(s: Float, tx: Float, ty: Float) {
        scale = s
        list.scaleX = s
        list.scaleY = s
        list.translationX = tx.coerceIn(width * (1 - s), 0f)
        list.translationY = ty.coerceIn(height * (1 - s), 0f)
    }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val s = (scale * d.scaleFactor).coerceIn(1f, MAX_SCALE)
            val k = s / scale
            // The point under the fingers stays under them.
            place(s, d.focusX - (d.focusX - list.translationX) * k, d.focusY - (d.focusY - list.translationY) * k)
            return true
        }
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
            onTap()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            place(1f, 0f, 0f)
            return true
        }
    })

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        pinch.onTouchEvent(ev)
        if (scale == 1f && ev.pointerCount == 1 && !owning) return super.dispatchTouchEvent(ev)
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

    private companion object {
        const val MAX_SCALE = 3f
    }
}
