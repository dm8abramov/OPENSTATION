package com.openstation.launcher

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView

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
        // Match the full-screen saver. Child order alone can't cover the elevated orb.
        elevation = SpatialUiKit.dp(host, 38).toFloat()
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
        translationY = 72 * resources.displayMetrics.density
    }
    private fun musicLine(size: Float, font: Int) = TextView(layer.context).apply {
        typeface = resources.getFont(font)
        textSize = size
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private val note = host.getDrawable(R.drawable.ic_sp_note)!!.mutate()
    private val title = musicLine(26f, R.font.ys_display_medium).apply {
        setCompoundDrawablesWithIntrinsicBounds(note, null, null, null)
        compoundDrawablePadding = SpatialUiKit.dp(host, 8)
    }
    private val artist = musicLine(21f, R.font.ys_display_regular)
    private val music = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        visibility = View.GONE
        addView(title, -2, -2)
        addView(artist, -2, -2)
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
            layer.visibility = View.VISIBLE
            onVisibility(true)
        } else if (active) schedule()
    }
    val visible get() = layer.visibility == View.VISIBLE

    init {
        layer.addView(time, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        layer.addView(date, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        layer.addView(music, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            val margin = SpatialUiKit.dp(host, 44)
            setMargins(margin, 0, margin, margin)
        })
        parent.addView(layer, FrameLayout.LayoutParams(-1, -1))
    }

    private fun style() {
        date.visibility = if (dark) View.GONE else View.VISIBLE
        time.setTextColor(if (dark) Color.rgb(131, 146, 165) else Color.WHITE)
        note.setTint(if (dark) time.currentTextColor else UiTokens.ACCENT)
        title.setTextColor(time.currentTextColor)
        artist.setTextColor(if (dark) Color.rgb(103, 116, 132) else UiTokens.TEXT_SECONDARY)
    }

    fun updateMusic(snap: YmPlayerSnapshot) {
        val track = snap.currentTrack
        if (!snap.playing || snap.paused || snap.buffering || track == null || track.title.isBlank()) {
            music.visibility = View.GONE
            return
        }
        if (title.text.toString() != track.title) title.text = track.title.withMusicSymbols()
        if (artist.text.toString() != track.artists) artist.text = track.artists.withMusicSymbols()
        artist.visibility = if (track.artists.isBlank()) View.GONE else View.VISIBLE
        music.visibility = View.VISIBLE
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
