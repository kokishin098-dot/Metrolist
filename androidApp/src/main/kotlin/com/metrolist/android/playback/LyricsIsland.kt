package com.metrolist.android.playback

import android.app.ActivityManager
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.model.LyricsEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Pillola in stile Dynamic Island che mostra il verso corrente sopra lo schermo. */
class LyricsIsland(
    private val context: Context,
    private val player: AndroidPlaybackPlayer,
    private val database: MusicDatabase,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val windows = context.getSystemService(WindowManager::class.java)
    private var view: LinearLayout? = null
    private lateinit var current: TextView
    private lateinit var next: TextView
    private var expanded = false
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        job =
            scope.launch(Dispatchers.Main) {
                var songId: String? = null
                var lines = emptyList<LyricsEntry>()
                var tick = 0
                while (isActive) {
                    val song = player.currentSong.value
                    // Ricarica al cambio brano e, se mancano, ogni 2 secondi.
                    if (song?.id != songId || (lines.isEmpty() && tick % 10 == 0)) {
                        songId = song?.id
                        lines =
                            songId?.let { database.dao().lyrics(it).first()?.lyrics }
                                ?.let { LyricsUtils.parseLyrics(it) }
                                .orEmpty()
                    }
                    tick++
                    if (song != null && shouldShow()) {
                        show()
                        val position = player.currentPosition.value
                        val index = lines.indexOfLast { it.time <= position }
                        val text = lines.getOrNull(index)?.text?.takeIf { it.isNotBlank() } ?: song.title
                        if (current.text.toString() != text) {
                            current.text = text
                            current.alpha = 0.2f
                            current.animate().alpha(1f).setDuration(220).start()
                        }
                        next.text = lines.getOrNull(index + 1)?.text ?: song.title
                        next.visibility = if (expanded) TextView.VISIBLE else TextView.GONE
                    } else {
                        hide()
                    }
                    delay(200)
                }
            }
    }

    fun stop() {
        job?.cancel()
        hide()
    }

    private fun shouldShow(): Boolean {
        if (!prefs.getBoolean(ENABLED, false) || !Settings.canDrawOverlays(context)) return false
        if (!player.isPlaying.value) return false
        if (!prefs.getBoolean(HIDE_IN_APP, true)) return true
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        return state.importance != ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    private fun label(size: Float, color: Int) =
        TextView(context).apply {
            textSize = size
            setTextColor(color)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }

    private fun show() {
        if (view != null) return
        current = label(14f, Color.WHITE)
        next = label(12f, Color.GRAY)
        val island =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumWidth = dp(150)
                setPadding(dp(18), dp(8), dp(18), dp(8))
                background =
                    GradientDrawable().apply {
                        setColor(Color.BLACK)
                        cornerRadius = dp(24).toFloat()
                    }
                addView(current)
                addView(next)
            }
        current.maxWidth = dp(280)
        next.maxWidth = dp(280)
        val params =
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = prefs.getInt(X, 0)
                y = prefs.getInt(Y, dp(8))
            }
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragged = false
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        island.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragged = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (prefs.getBoolean(MOVABLE, false) && (dragged || abs(dx) > slop || abs(dy) > slop)) {
                        dragged = true
                        params.x = startX + dx.toInt()
                        params.y = startY + dy.toInt()
                        windows.updateViewLayout(v, params)
                    }
                }
                MotionEvent.ACTION_UP ->
                    if (dragged) {
                        prefs.edit().putInt(X, params.x).putInt(Y, params.y).apply()
                    } else {
                        expanded = !expanded
                    }
            }
            true
        }
        runCatching { windows.addView(island, params) }.onSuccess { view = island }
    }

    private fun hide() {
        view?.let { runCatching { windows.removeView(it) } }
        view = null
    }

    companion object {
        const val PREFS = "lyrics_island"
        const val ENABLED = "enabled"
        const val MOVABLE = "movable"
        const val HIDE_IN_APP = "hide_in_app"
        const val X = "x"
        const val Y = "y"
    }
}
