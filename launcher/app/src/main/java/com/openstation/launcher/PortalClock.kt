package com.openstation.launcher

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextClock

internal object PortalClockPolicy {
    fun delay(night: Boolean) = if (night) 30_000L else 90_000L
    fun dark(previous: Boolean, lux: Double) = lux < if (previous) 18.0 else 9.0
}

/** Opaque layer over the dashboard. The first gesture only wakes the screen. */
internal class PortalClock(
    host: Activity,
    parent: FrameLayout,
    private val allowed: () -> Boolean,
    private val onVisibility: (Boolean) -> Unit
) {
    private val layer = FrameLayout(host).apply {
        setBackgroundColor(Color.BLACK)
        visibility = View.GONE
        isClickable = true
    }
    private val time = TextClock(host).apply {
        format12Hour = "HH:mm"
        format24Hour = "HH:mm"
        textSize = 116f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        gravity = Gravity.CENTER
    }
    private val date = TextClock(host).apply {
        format12Hour = "EEEE, d MMMM"
        format24Hour = "EEEE, d MMMM"
        setTextColor(Color.LTGRAY)
        textSize = 24f
        gravity = Gravity.CENTER
        translationY = 100 * resources.displayMetrics.density
    }
    private var active = false
    private var dark = false
    private val ambient = AmbientDisplay(host, host.window) {
        dark = it
        style()
        if (!visible) schedule(if (it) 2500L else PortalClockPolicy.delay(false))
    }
    private val show = Runnable {
        if (active && allowed()) {
            style()
            layer.bringToFront()
            layer.visibility = View.VISIBLE
            onVisibility(true)
        } else if (active) schedule()
    }
    val visible get() = layer.visibility == View.VISIBLE

    init {
        layer.addView(time, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        layer.addView(date, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        parent.addView(layer, FrameLayout.LayoutParams(-1, -1))
    }

    private fun style() {
        date.visibility = if (dark) View.GONE else View.VISIBLE
        time.setTextColor(if (dark) Color.rgb(131, 146, 165) else Color.WHITE)
    }

    fun resume() {
        active = true
        ambient.start()
        schedule()
    }

    fun pause() {
        active = false
        ambient.stop()
        wake()
    }

    fun schedule(delay: Long = PortalClockPolicy.delay(dark)) {
        layer.removeCallbacks(show)
        if (active) layer.postDelayed(show, delay)
    }

    fun wake(): Boolean {
        val wasVisible = visible
        if (wasVisible) {
            layer.visibility = View.GONE
            onVisibility(false)
        }
        schedule()
        return wasVisible
    }

    fun check() {
        if (visible && !allowed()) wake()
    }
}
