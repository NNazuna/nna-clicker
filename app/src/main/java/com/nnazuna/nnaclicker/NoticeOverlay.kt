package com.nnazuna.nnaclicker

import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import android.view.WindowManager
import android.widget.TextView

/**
 * Message card next to the floating panel, for why playback stopped. Android drops toasts of an
 * app in the background when its notifications are off, so a toast may never be seen there.
 * Tap it to close; it also goes away by itself.
 */
internal class NoticeOverlay(svc: RecorderService) : ServiceOverlay(svc) {
    private var view: View? = null
    private val hide = Runnable { remove() }

    fun show(msg: String) {
        remove()
        val card = TextView(svc).apply {
            text = L.t(msg)
            setTextColor(OverlayPalette.INK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Ui.font(svc, 1)
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            background = GradientDrawable().apply {
                cornerRadius = dp(18f).toFloat()
                setColor(OverlayPalette.SURFACE)
                setStroke(dp(1f), COLOR_REC)
            }
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setOnClickListener { remove() }
        }
        val size = screenSize()
        val w = minOf(dp(300f), size.x - dp(16f))
        card.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(size.y, View.MeasureSpec.AT_MOST),
        )
        val h = card.measuredHeight
        val params = overlayParams(
            w, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        )
        // Below the panel, or above it when there is no room.
        val at = svc.panelPosition()
        params.x = at.x.coerceIn(0, maxOf(0, size.x - w))
        val panelH = panel?.height?.takeIf { it > 0 } ?: dp(52f)
        val below = at.y + panelH + dp(6f)
        params.y = (if (below + h <= size.y) below else at.y - h - dp(6f)).coerceIn(0, maxOf(0, size.y - h))
        if (runCatching { wm.addView(card, params) }.isFailure) {
            toast(msg)
            return
        }
        view = card
        handler.postDelayed(hide, SHOW_MS)
    }

    fun remove() {
        handler.removeCallbacks(hide)
        view?.let { runCatching { wm.removeView(it) } }
        view = null
    }

    private companion object {
        const val SHOW_MS = 10_000L
    }
}
