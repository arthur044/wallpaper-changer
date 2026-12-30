package io.github.arthur044.wallpaperchanger.bubble

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import io.github.arthur044.wallpaperchanger.R
import io.github.arthur044.wallpaperchanger.core.lyrics.BubblePosition
import io.github.arthur044.wallpaperchanger.core.lyrics.LyricsBubbleSize
import io.github.arthur044.wallpaperchanger.core.lyrics.overCloseTarget
import io.github.arthur044.wallpaperchanger.core.lyrics.placeBubble
import io.github.arthur044.wallpaperchanger.core.lyrics.snapBubble
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The floating lyrics bubble's window (Android only): a small rounded card
 * over any app, drawn with plain Views (no Compose in an overlay). It is
 * dragged with a finger and snaps to the nearer side when let go; a tap calls
 * [onTap], and dropping it on the close target at the bottom calls [onClose].
 *
 * Main thread only. Adding the window can fail (the overlay permission was
 * revoked, the token is gone): [show] then reports false and leaves nothing
 * behind.
 */
class LyricsBubble(
    private val context: Context,
    private val onTap: () -> Unit,
    private val onClose: () -> Unit,
    private val onMoved: (BubblePosition) -> Unit,
) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    var position: BubblePosition = BubblePosition.DEFAULT

    private var root: Root? = null
    private var text: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var closeTarget: View? = null
    private var size: LyricsBubbleSize = LyricsBubbleSize.DEFAULT
    private var dragging = false
    private var lastLook: Look? = null

    private data class Look(val line: String?, val size: LyricsBubbleSize, val background: Int, val textColor: Int)

    val isShown: Boolean get() = root != null

    /** Shows [line] (null: a break, drawn as ♪) on [background]/[textColor]. False if the window could not be added. */
    fun show(line: String?, size: LyricsBubbleSize, background: Int, textColor: Int): Boolean {
        val look = Look(line, size, background, textColor)
        // Inputs come in bursts: the same look again is not worth a setText (and a layout pass).
        if (root != null && look == lastLook) return true
        val shown = root ?: create(size) ?: return false
        lastLook = look
        if (size != this.size) resize(size)
        text?.apply {
            this.text = line ?: context.getString(R.string.lyrics_widget_break)
            setTextColor(textColor)
        }
        (shown.background as GradientDrawable).setColor(background)
        return true
    }

    fun hide() {
        lastLook = null
        hideCloseTarget()
        root?.let { remove(it) }
        root = null
        text = null
        params = null
    }

    private fun create(size: LyricsBubbleSize): Root? {
        this.size = size
        val label = TextView(context).apply {
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
        }
        val view = Root(context).apply {
            background = GradientDrawable().apply { cornerRadius = dp(18).toFloat() }
            setPadding(dp(PADDING_H_DP), dp(8), dp(PADDING_H_DP), dp(8))
            elevation = dp(4).toFloat()
            addView(label, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
            // Its width follows the line: keep it against its side (not while a finger holds it).
            addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                if (right - left != oldRight - oldLeft && !dragging) post { place() }
            }
        }
        styleText(label, size)
        // As wide as the line, up to the size's width: a short line or a break is a small pill.
        val layout = overlayParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT)
        text = label
        params = layout
        root = view
        attachTouch(view)
        if (!add(view, layout)) {
            root = null
            text = null
            params = null
            return null
        }
        // Placed once its height is known.
        view.post { place() }
        return view
    }

    private fun resize(size: LyricsBubbleSize) {
        this.size = size
        text?.let { styleText(it, size) }
        val view = root ?: return
        view.requestLayout()
    }

    private fun styleText(label: TextView, size: LyricsBubbleSize) {
        label.maxLines = size.maxLines
        label.maxWidth = dp(size.widthDp) - dp(PADDING_H_DP) * 2
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, size.textSp)
    }

    /** Puts the bubble at [position] in the current screen (after a rotation too). */
    private fun place() {
        val view = root ?: return
        val layout = params ?: return
        val area = area()
        val point = placeBubble(position, view.width, view.height, area.width, area.height, dp(MARGIN_DP))
        layout.x = point.x
        layout.y = area.top + point.y
        update(view, layout)
    }

    @SuppressLint("ClickableViewAccessibility") // a tap opens the app; there is no other action to expose
    private fun attachTouch(view: View) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        view.setOnTouchListener { _, event ->
            val layout = params ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = layout.x
                    startY = layout.y
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                        showCloseTarget()
                    }
                    if (dragging) {
                        layout.x = startX + dx.roundToInt()
                        layout.y = startY + dy.roundToInt()
                        update(view, layout)
                        // The close target grows while the bubble is over it.
                        val scale = if (overClose(event)) CLOSE_HOVER_SCALE else 1f
                        closeTarget?.apply {
                            scaleX = scale
                            scaleY = scale
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
                        onTap()
                    } else if (overClose(event)) {
                        hideCloseTarget()
                        onClose()
                    } else {
                        hideCloseTarget()
                        val area = area()
                        position = snapBubble(layout.x, layout.y - area.top, view.width, view.height, area.width, area.height)
                        place()
                        onMoved(position)
                    }
                    dragging = false
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        hideCloseTarget()
                        place()
                    }
                    dragging = false
                }
            }
            true
        }
    }

    private fun overClose(event: MotionEvent): Boolean {
        val target = closeTarget ?: return false
        val location = IntArray(2).also(target::getLocationOnScreen)
        val radius = target.width / 2f
        return overCloseTarget(event.rawX, event.rawY, location[0] + radius, location[1] + target.height / 2f, radius + dp(CLOSE_SLACK_DP))
    }

    private fun showCloseTarget() {
        if (closeTarget != null) return
        val side = dp(CLOSE_SIZE_DP)
        val view = TextView(context).apply {
            text = "✕"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(CLOSE_COLOR)
            }
            contentDescription = context.getString(R.string.lyrics_bubble_close)
        }
        val layout = overlayParams(side, side).apply {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = 0
            y = dp(CLOSE_BOTTOM_DP)
        }
        if (add(view, layout)) closeTarget = view
    }

    private fun hideCloseTarget() {
        closeTarget?.let { remove(it) }
        closeTarget = null
    }

    private fun overlayParams(width: Int, height: Int) = WindowManager.LayoutParams(
        width,
        height,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun add(view: View, layout: WindowManager.LayoutParams): Boolean = try {
        windows.addView(view, layout)
        true
    } catch (e: WindowManager.BadTokenException) {
        Log.w(TAG, "Could not add the lyrics bubble", e)
        false
    } catch (e: SecurityException) { // the overlay permission was revoked
        Log.w(TAG, "Could not add the lyrics bubble", e)
        false
    }

    private fun update(view: View, layout: WindowManager.LayoutParams) {
        try {
            windows.updateViewLayout(view, layout)
        } catch (e: IllegalArgumentException) { // not attached any more
            Log.w(TAG, "Could not move the lyrics bubble", e)
        }
    }

    private fun remove(view: View) {
        try {
            windows.removeViewImmediate(view)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "The lyrics bubble was already gone", e)
        }
    }

    /** Where the bubble may rest: the whole screen, minus room for the status and navigation bars. */
    private fun area(): Area {
        val metrics = context.resources.displayMetrics
        val (width, height) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windows.currentWindowMetrics.bounds.let { it.width() to it.height() }
        } else {
            metrics.widthPixels to metrics.heightPixels
        }
        val top = dp(TOP_ROOM_DP)
        return Area(top, width, (height - top - dp(BOTTOM_ROOM_DP)).coerceAtLeast(0))
    }

    private fun dp(value: Int): Int = (value * density).roundToInt()

    private data class Area(val top: Int, val width: Int, val height: Int)

    /** Re-places the bubble when the screen turns or a foldable opens. */
    private inner class Root(context: Context) : FrameLayout(context) {
        override fun onConfigurationChanged(newConfig: Configuration?) {
            super.onConfigurationChanged(newConfig)
            post { place() }
        }
    }

    private companion object {
        const val TAG = "LyricsBubble"
        const val MARGIN_DP = 8
        const val PADDING_H_DP = 14
        const val TOP_ROOM_DP = 32
        const val BOTTOM_ROOM_DP = 56
        const val CLOSE_SIZE_DP = 56
        const val CLOSE_BOTTOM_DP = 48
        const val CLOSE_SLACK_DP = 24
        const val CLOSE_COLOR = 0xCC202020.toInt()
        const val CLOSE_HOVER_SCALE = 1.25f
    }
}
