package com.ticiqi.prompter

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.Choreographer
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.TextView
import kotlin.math.abs

/**
 * 显示台词并匀速向上滚动的视图。
 *
 * 滚动用 Choreographer 按每一帧的真实时间差推进（像素/秒），
 * 所以 60Hz、90Hz、120Hz 的屏幕上速度一样，也不会因为掉帧变慢。
 * 位置用 translationY（浮点数）表示，低速时也很顺滑。
 */
class PrompterView(context: Context) : ViewGroup(context) {

    private val density = resources.displayMetrics.density
    private val sidePadding = (16 * density).toInt()
    private val topInset = 10 * density

    private val textView = TextView(context).apply {
        setTextColor(Color.WHITE)
        setLineSpacing(0f, 1.35f)
        setShadowLayer(6f, 0f, 2f, Color.BLACK)
    }

    private val choreographer = Choreographer.getInstance()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var lastFrameNanos = 0L
    private var dragging = false
    private var downY = 0f
    private var lastY = 0f

    /** 改字号后要保持阅读位置的比例；<0 表示没有待处理。 */
    private var pendingRatio = -1f

    /** 滚动速度，像素/秒 */
    var speedPxPerSec = 60f

    /** 单击文字（非拖动）时回调 */
    var onTap: (() -> Unit)? = null

    /** 滚到结尾自动停止时回调 */
    var onReachEnd: (() -> Unit)? = null

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!playing) return
            if (lastFrameNanos != 0L && !dragging) {
                val dt = ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.1f)
                scrollPos += speedPxPerSec * dt
                if (isAtEnd()) {
                    playing = false
                    onReachEnd?.invoke()
                    return
                }
            }
            lastFrameNanos = frameTimeNanos
            choreographer.postFrameCallback(this)
        }
    }

    var playing = false
        set(value) {
            if (field == value) return
            field = value
            lastFrameNanos = 0L
            choreographer.removeFrameCallback(frameCallback)
            if (value) choreographer.postFrameCallback(frameCallback)
        }

    /** 已向上滚过的距离（像素） */
    var scrollPos = 0f
        set(value) {
            field = value.coerceIn(0f, maxScroll())
            textView.translationY = topInset - field
        }

    private val fadeLength = 28 * density

    init {
        addView(textView)
        scrollPos = 0f
        // 上下边缘渐隐，被裁到一半的行不会显得生硬
        setWillNotDraw(false)
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(fadeLength.toInt())
    }

    override fun getTopFadingEdgeStrength(): Float =
        ((scrollPos - topInset) / fadeLength).coerceIn(0f, 1f)

    override fun getBottomFadingEdgeStrength(): Float =
        ((topInset - scrollPos + textView.measuredHeight - height) / fadeLength).coerceIn(0f, 1f)

    fun setScript(text: String) {
        textView.text = text
        scrollPos = 0f
    }

    fun setFontSizeSp(sp: Float) {
        val px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)
        if (abs(textView.textSize - px) < 0.5f) return
        val max = maxScroll()
        pendingRatio = if (max > 0f) scrollPos / max else 0f
        textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    }

    fun isAtEnd(): Boolean = scrollPos >= maxScroll() - 0.5f

    /** 最后一行停在视图上方约 1/3 处就算到底 */
    private fun maxScroll(): Float =
        (textView.measuredHeight - height * 0.35f).coerceAtLeast(0f)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        // 文字高度不受视图高度限制，超出部分靠平移显示
        textView.measure(
            MeasureSpec.makeMeasureSpec((w - 2 * sidePadding).coerceAtLeast(0), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        textView.layout(sidePadding, 0, sidePadding + textView.measuredWidth, textView.measuredHeight)
        val ratio = pendingRatio
        pendingRatio = -1f
        val target = if (ratio >= 0f) ratio * maxScroll() else scrollPos
        scrollPos = target
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = event.y
                lastY = event.y
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(event.y - downY) > touchSlop) {
                    dragging = true
                    lastY = event.y
                }
                if (dragging) {
                    scrollPos -= event.y - lastY
                    lastY = event.y
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!dragging) performClick()
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        onTap?.invoke()
        return true
    }

    override fun onDetachedFromWindow() {
        playing = false
        super.onDetachedFromWindow()
    }
}
