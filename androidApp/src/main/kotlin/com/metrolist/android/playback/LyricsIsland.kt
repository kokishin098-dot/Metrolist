package com.metrolist.android.playback

import android.app.ActivityManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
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
    private var view: IslandView? = null
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        job =
            scope.launch(Dispatchers.Main) {
                var songId: String? = null
                var lines = emptyList<LyricsEntry>()
                var tick = 0
                while (isActive) {
                    val song = player.currentSong.value
                    // Ricarica al cambio brano e, se mancano, ogni 2 secondi circa.
                    if (song?.id != songId || (lines.isEmpty() && tick % 60 == 0)) {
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
                        val line = lines.getOrNull(index)
                        val end = lines.getOrNull(index + 1)?.time ?: ((line?.time ?: 0L) + 4000L)
                        // Un verso ripetuto almeno tre volte è quasi sempre il ritornello.
                        val isChorus = line != null && line.text.isNotBlank() && lines.count { it.text == line.text } >= 3
                        view?.update(line, end, position, song.title, isChorus)
                    } else {
                        hide()
                    }
                    delay(33)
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

    private fun show() {
        if (view != null) return
        val island = IslandView(context)
        val params =
            WindowManager.LayoutParams(
                (context.resources.displayMetrics.widthPixels * 0.76f).toInt(),
                dp(44),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = prefs.getInt(X, 0)
                y = prefs.getInt(Y, dp(6))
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

/** Pillola lunga: parole ai lati della fotocamera, che compaiono a tempo con il canto. */
private class IslandView(context: Context) : View(context) {
    private class Word(val text: String, val start: Long)

    private class Effect(
        val color: Int,
        val symbol: String,
        val words: String,
        val shake: Boolean = false,
        val islandShake: Boolean = false,
        val sky: Boolean = false,
    )

    private var chorus = false

    /** Parola senza accenti né punteggiatura, confrontata per intero. */
    private fun effectFor(word: String): Effect? {
        val clean =
            java.text.Normalizer.normalize(word.lowercase(), java.text.Normalizer.Form.NFD).filter { it in 'a'..'z' }
        return EFFECTS.firstOrNull { clean in it.words.split(" ") }
    }

    private val TINTS =
        intArrayOf(Color.rgb(160, 220, 255), Color.rgb(255, 200, 140), Color.rgb(190, 255, 200), Color.rgb(230, 190, 255))

    private val EFFECTS =
        listOf(
            Effect(Color.rgb(255, 120, 170), "♥", "cuore amore amor bacio baci love heart"),
            Effect(Color.rgb(255, 120, 170), "♪", "musica swing music dance ballare balla"),
            Effect(Color.rgb(255, 120, 170), "~", "tremare trema tremo shake", shake = true),
            Effect(Color.rgb(255, 120, 170), "≋", "rumore noise boom", shake = true, islandShake = true),
            Effect(Color.rgb(255, 225, 90), "♫", "suona suonare sound"),
            Effect(Color.rgb(200, 160, 120), "━", "trave"),
            Effect(Color.rgb(200, 170, 255), "☁", "cielo sky paradiso", sky = true),
            Effect(Color.rgb(255, 150, 60), "✦", "fuoco fiamme sole fire burn"),
            Effect(Color.rgb(100, 190, 255), "•", "mare pioggia acqua lacrime rain"),
            Effect(Color.rgb(255, 225, 120), "★", "stelle stella luna notte stasera night stars"),
            Effect(Color.rgb(150, 230, 200), "○", "mondo vita world life"),
            Effect(Color.rgb(235, 200, 150), "✧", "ricordo ricordi quello promesse promessa remember"),
            Effect(Color.rgb(190, 200, 230), "…", "silenzio silence"),
            Effect(Color.rgb(255, 80, 80), "!", "no mai basta moriro andro odio rabbia forte urlo grido libero stop never fight wild crazy power", shake = true),
            Effect(Color.rgb(120, 255, 220), "↑", "vola volare voglio up high higher fly alive"),
        )

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private var words = emptyList<Word>()
    private var key = ""
    private var position = 0L

    fun update(line: LyricsEntry?, end: Long, now: Long, title: String, isChorus: Boolean) {
        chorus = isChorus
        val text = line?.text?.takeIf { it.isNotBlank() } ?: title
        val newKey = "${line?.time}$text"
        if (newKey != key) {
            key = newKey
            val timed = line?.words?.map { Word(it.text.trim(), (it.startTime * 1000).toLong()) }
            val plain = text.split(" ").filter { it.isNotBlank() }
            // Senza tempi per parola, le distribuisco sulla durata del verso.
            val step = ((end - (line?.time ?: 0L)) * 0.7f / plain.size.coerceAtLeast(1)).toLong()
            words = timed?.filter { it.text.isNotEmpty() }?.takeIf { it.isNotEmpty() }
                ?: plain.mapIndexed { i, w -> Word(w, (line?.time ?: 0L) + i * step) }
        }
        position = now
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val middle = h / 2
        paint.textAlign = Paint.Align.LEFT
        paint.setShadowLayer(0f, 0f, 0f, 0)
        paint.color = Color.BLACK
        // Effetti della parola appena cantata sull'intera isola.
        val latest = words.lastOrNull { position >= it.start && position - it.start < 1500 }
        val big = latest?.let { effectFor(it.text) }
        canvas.scale(0.95f, 0.9f, w / 2, middle)
        if (big?.islandShake == true) {
            canvas.translate(kotlin.math.sin(position / 16.0).toFloat() * 4 * density, 0f)
        }
        canvas.drawRoundRect(0f, 0f, w, h, middle, middle, paint)
        if (big?.sky == true) {
            paint.shader =
                android.graphics.LinearGradient(0f, 0f, 0f, h, Color.rgb(190, 150, 255), Color.BLACK, android.graphics.Shader.TileMode.CLAMP)
            canvas.drawRoundRect(0f, 0f, w, h, middle, middle, paint)
            paint.shader = null
        }
        if (chorus) drawBurst(canvas, w, h)
        when (Math.floorMod(key.hashCode(), 3)) {
            0 -> drawStars(canvas, w, h)
            1 -> drawComets(canvas, w, h)
            else -> drawDust(canvas, w, h)
        }

        // Cerchio luminoso al centro, attorno alla fotocamera.
        paint.color = Color.rgb(190, 130, 90)
        paint.setShadowLayer(10 * density, 0f, 0f, paint.color)
        canvas.drawCircle(w / 2, middle, 13 * density, paint)
        paint.setShadowLayer(0f, 0f, 0f, 0)

        // Metà delle lettere a sinistra della fotocamera, il resto a destra.
        val total = words.sumOf { it.text.length }
        var letters = 0
        val split = words.indexOfFirst { letters += it.text.length; letters * 2 >= total } + 1
        val gap = 22 * density
        drawSide(canvas, words.take(split), w / 2 - gap, true)
        drawSide(canvas, words.drop(split), w / 2 + gap, false)
    }

    private fun drawSide(canvas: Canvas, side: List<Word>, edge: Float, left: Boolean) {
        if (side.isEmpty()) return
        val full = side.joinToString(" ") { it.text }
        paint.textSize = 15 * density
        val room = width / 2f - 34 * density
        val measured = paint.measureText(full)
        if (measured > room) paint.textSize *= room / measured
        var x = if (left) edge - paint.measureText(full) else edge
        val space = paint.measureText(" ")
        for (word in side) {
            val wordWidth = paint.measureText(word.text)
            val age = position - word.start
            if (age >= 0) {
                val enter = (age / 220f).coerceAtMost(1f)
                val clean = word.text.lowercase()
                val effect = effectFor(word.text)
                val long = clean.length >= 5
                paint.color = effect?.color ?: Color.WHITE
                paint.alpha = (255 * enter).toInt()
                val glow = if (age < 600) 8 * density else 2 * density
                paint.setShadowLayer(if (long) glow * 1.4f else glow, 0f, 0f, effect?.color ?: Color.rgb(150, 205, 255))
                val y = height / 2f + paint.textSize * 0.35f
                val rest = 1 - enter
                canvas.save()
                if (effect?.shake == true && age < 1200) {
                    canvas.translate(kotlin.math.sin(age / 18.0).toFloat() * 2.5f * density, 0f)
                }
                // Ogni parola entra a modo suo; lo stile dipende dalla parola stessa.
                when (Math.floorMod(clean.hashCode(), 6)) {
                    0 -> canvas.translate(0f, rest * 12 * density) // sale
                    1 -> canvas.translate(0f, -rest * 12 * density) // cade
                    2 -> canvas.translate(rest * 20 * density, 0f) // scivola
                    3 -> canvas.scale(1 + rest, 1 + rest, x + wordWidth / 2, height / 2f) // zoom
                    4 -> canvas.rotate(rest * 35, x + wordWidth / 2, height / 2f) // ruota
                    else -> {
                        // onda: ondeggia mentre è appena cantata
                        val strength = (1 - age / 900f).coerceAtLeast(0f)
                        canvas.translate(0f, kotlin.math.sin(age / 70.0).toFloat() * 3 * density * strength)
                    }
                }
                if (effect == null && long && age < 900) {
                    val tint = TINTS[Math.floorMod(clean.hashCode(), TINTS.size)]
                    paint.color = tint
                    paint.alpha = (255 * enter).toInt()
                    paint.setShadowLayer(12 * density, 0f, 0f, tint)
                }
                canvas.drawText(word.text, x, y, paint)
                canvas.restore()
                if (effect != null) {
                    paint.textSize *= 0.6f
                    val rise = (position % 1200) / 1200f * height / 2
                    canvas.drawText(effect.symbol, x + wordWidth, height - rise, paint)
                    canvas.drawText(effect.symbol, x, height / 3f + rise / 2, paint)
                    paint.textSize /= 0.6f
                }
            }
            x += wordWidth + space
        }
    }

    /** Scintille colorate durante il ritornello. */
    private fun drawBurst(canvas: Canvas, w: Float, h: Float) {
        repeat(18) { i ->
            val progress = ((position + i * 131) % 900) / 900f
            val side = if (i % 2 == 0) -1 else 1
            paint.color = TINTS[i % TINTS.size]
            paint.alpha = (220 * (1 - progress)).toInt()
            val x = w / 2 + side * progress * w / 2
            val y = h / 2 + kotlin.math.sin(i * 2.4).toFloat() * progress * h / 2
            canvas.drawCircle(x, y, density * 1.8f, paint)
        }
    }

    /** Scie che attraversano la pillola. */
    private fun drawComets(canvas: Canvas, w: Float, h: Float) {
        paint.color = Color.WHITE
        paint.strokeWidth = density
        repeat(4) { i ->
            val x = (position * (0.12f + i * 0.03f) * density / 2 + i * w / 4) % w
            val y = h * (0.2f + i * 0.2f)
            for (part in 0..3) {
                paint.alpha = 140 - part * 35
                canvas.drawLine(x - part * 8 * density, y, x - (part + 1) * 8 * density, y, paint)
            }
        }
    }

    /** Puntini che brillano. */
    private fun drawDust(canvas: Canvas, w: Float, h: Float) {
        paint.color = Color.WHITE
        repeat(24) { i ->
            paint.alpha = 80 + (75 * kotlin.math.sin(position / 250.0 + i)).toInt()
            canvas.drawCircle(w * ((i * 37 % 97) / 97f), h * ((i * 53 % 89) / 89f), density, paint)
        }
    }

    /** Costellazione che scintilla dietro le parole. */
    private fun drawStars(canvas: Canvas, w: Float, h: Float) {
        val heights = floatArrayOf(0.55f, 0.75f, 0.25f, 0.6f, 0.72f, 0.2f, 0.62f, 0.7f, 0.4f)
        var lastX = 0f
        var lastY = 0f
        paint.strokeWidth = density * 0.6f
        heights.forEachIndexed { i, part ->
            val x = w * (0.1f + i * 0.1f)
            val y = h * part
            paint.color = Color.WHITE
            if (i > 0) {
                paint.alpha = 45
                canvas.drawLine(lastX, lastY, x, y, paint)
            }
            paint.alpha = 90 + (90 * kotlin.math.sin(position / 300.0 + i * 1.7)).toInt()
            canvas.drawCircle(x, y, density * 1.3f, paint)
            lastX = x
            lastY = y
        }
    }
}
