package org.dolphinemu.dolphinemu.ui.main

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import org.dolphinemu.dolphinemu.features.input.model.InputOverrider
import org.dolphinemu.dolphinemu.features.settings.model.IntSetting
import java.nio.ByteBuffer
import java.nio.ByteOrder

// ---------------------------------------------------------------------------
// HUD de controles na tela (estilo do jogo para celular)
// ---------------------------------------------------------------------------

/** Qual botão do Wii cada botão da HUD aperta. Fica salvo nas preferências do app. */
object InazumaMap {
    // (chave, texto mostrado na lista)
    val hudButtons = listOf(
        "PASSE" to "PASSE",
        "CHUTAR" to "CHUTAR",
        "CORRER" to "CORRER",
        "TROCAR" to "TROCAR",
        "C+Z" to "C+Z",
        "+" to "+",
        "-" to "-"
    )

    val options = listOf("A", "B", "1", "2", "+", "-", "Home", "C", "Z", "C+Z")

    private fun default(key: String): String = when (key) {
        "PASSE" -> "A"
        "CHUTAR" -> "B"
        "CORRER" -> "Z"
        "TROCAR" -> "C"
        "+" -> "+"
        "-" -> "-"
        else -> "C+Z"
    }

    fun current(ctx: Context, key: String): String =
        ctx.getSharedPreferences("inazuma", Context.MODE_PRIVATE)
            .getString("map_$key", null)?.takeIf { it in options } ?: default(key)

    fun save(ctx: Context, key: String, value: String) {
        ctx.getSharedPreferences("inazuma", Context.MODE_PRIVATE)
            .edit().putString("map_$key", value).apply()
    }

    fun next(value: String): String = options[(options.indexOf(value) + 1) % options.size]

    // ids do InputOverrider.ControlId
    fun idsFor(name: String): IntArray = when (name) {
        "A" -> intArrayOf(InputOverrider.ControlId.WIIMOTE_A_BUTTON)
        "B" -> intArrayOf(InputOverrider.ControlId.WIIMOTE_B_BUTTON)
        "1" -> intArrayOf(InputOverrider.ControlId.WIIMOTE_ONE_BUTTON)
        "2" -> intArrayOf(InputOverrider.ControlId.WIIMOTE_TWO_BUTTON)
        "+" -> intArrayOf(InputOverrider.ControlId.WIIMOTE_PLUS_BUTTON)
        "-" -> intArrayOf(InputOverrider.ControlId.WIIMOTE_MINUS_BUTTON)
        "Home" -> intArrayOf(InputOverrider.ControlId.WIIMOTE_HOME_BUTTON)
        "C" -> intArrayOf(InputOverrider.ControlId.NUNCHUK_C_BUTTON)
        "Z" -> intArrayOf(InputOverrider.ControlId.NUNCHUK_Z_BUTTON)
        else -> intArrayOf(
            InputOverrider.ControlId.NUNCHUK_C_BUTTON,
            InputOverrider.ControlId.NUNCHUK_Z_BUTTON
        )
    }
}

class InazumaHud @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    View(context, attrs) {

    private class Btn(val key: String, val x: Float, val y: Float, val r: Float, val style: Int, val anchor: Int)

    private val buttons = listOf(
        Btn("PASSE", 1087f, 503f, 75f, 0, 1),
        Btn("CORRER", 1250f, 448f, 78f, 4, 1),
        Btn("CHUTAR", 1238f, 645f, 92f, 2, 1),
        Btn("TROCAR", 1052f, 665f, 80f, 5, 1),
        Btn("C+Z", 443f, 475f, 49f, 0, 0),
        Btn("+", 740f, 685f, 45f, 0, 2),
        Btn("-", 852f, 685f, 45f, 0, 2)
    )

    // posições na imagem de referência (1376x768)
    private val stickX0 = 232f
    private val stickY0 = 558f
    private val stickR0 = 158f
    private val dpadX0 = 459f
    private val dpadY0 = 668f
    private val dpadHalf0 = 65f

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    private var controlScale = 1f

    // estado
    private val pointerTarget = HashMap<Int, Int>() // idDoDedo -> alvo (0 analógico, 1 direcional, 100+i botão)
    private var stickX = 0f
    private var stickY = 0f
    private var dpadUp = false
    private var dpadDown = false
    private var dpadLeft = false
    private var dpadRight = false
    private val pressedKeys = HashSet<String>()
    private val sent = HashMap<Int, Double>()

    // minimapa (posições lidas da memória do jogo)
    private val mmHandler = Handler(Looper.getMainLooper())
    private val mmBuffer = ByteArray(MM_LEN)
    private val mmX = FloatArray(22)
    private val mmY = FloatArray(22)
    private val mmBlue = BooleanArray(22)
    private var mmBallX = 0f
    private var mmBallY = 0f
    private var mmValid = false
    private var mmEnabled = true
    private var mmSwap = false
    private var mmRunning = false
    private val mmTick = object : Runnable {
        override fun run() {
            if (!mmRunning) return
            readMinimap()
            invalidate()
            mmHandler.postDelayed(this, 66)
        }
    }
    private val targets = HashMap<String, IntArray>()

    init {
        isClickable = true
        try {
            val scale = IntSetting.MAIN_CONTROL_SCALE.int
            controlScale = (scale / 50f).coerceIn(0.5f, 2f)
            alpha = (IntSetting.MAIN_CONTROL_OPACITY.int / 100f).coerceIn(0.1f, 1f)
        } catch (_: Throwable) {
        }
        for (b in buttons) targets[b.key] = InazumaMap.idsFor(InazumaMap.current(context, b.key))
        val p = context.getSharedPreferences("inazuma", Context.MODE_PRIVATE)
        mmEnabled = p.getBoolean("minimap", true)
        mmSwap = p.getBoolean("minimap_swap", false)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (mmEnabled && !mmRunning) {
            mmRunning = true
            mmHandler.post(mmTick)
        }
    }

    private fun f(bb: ByteBuffer, i: Int): Float = bb.getFloat(i)

    /** Lê as posições dos 22 jogadores e da bola direto da memória do jogo. */
    private fun readMinimap() {
        mmValid = false
        try {
            if (!InazumaMemory.read(MM_ADDR, mmBuffer)) return
        } catch (_: Throwable) {
            return
        }
        val bb = ByteBuffer.wrap(mmBuffer).order(ByteOrder.BIG_ENDIAN)
        var good = 0
        for (i in 0 until 22) {
            val base = 0x100 + i * 0x100
            val x = f(bb, base + 0xC)
            val y = f(bb, base + 0x8)
            val flags = bb.getShort(base + 0x36).toInt() and 0xFFFF
            mmX[i] = x
            mmY[i] = y
            val team = (flags and 0x20) != 0
            mmBlue[i] = if (mmSwap) !team else team
            if (!x.isNaN() && !y.isNaN() && Math.abs(x) < 80f && Math.abs(y) < 60f) good++
        }
        mmBallX = f(bb, 0xC)
        mmBallY = f(bb, 0x8)
        mmValid = good >= 18
    }

    private fun drawMinimap(canvas: Canvas) {
        if (!mmEnabled || !mmValid) return
        val s = s()
        val w = 300f * s
        val hh = w * (2f * 34.5f) / (2f * 49f)
        val cx = width / 2f
        val top = 14f * s
        val rc = RectF(cx - w / 2, top, cx + w / 2, top + hh)

        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#661B8A3A")
        canvas.drawRoundRect(rc, 8f * s, 8f * s, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f * s
        paint.color = Color.parseColor("#CCFFFFFF")
        canvas.drawRoundRect(rc, 8f * s, 8f * s, paint)
        canvas.drawLine(cx, rc.top, cx, rc.bottom, paint)
        canvas.drawCircle(cx, rc.centerY(), hh * 0.17f, paint)
        // áreas dos gols
        val bw = w * 0.15f
        val bh = hh * 0.5f
        canvas.drawRect(rc.left, rc.centerY() - bh / 2, rc.left + bw, rc.centerY() + bh / 2, paint)
        canvas.drawRect(rc.right - bw, rc.centerY() - bh / 2, rc.right, rc.centerY() + bh / 2, paint)

        val dot = 7f * s
        for (i in 0 until 22) {
            val x = mmX[i]
            val y = mmY[i]
            if (x.isNaN() || y.isNaN()) continue
            val sx = cx + (x / 49f).coerceIn(-1f, 1f) * (w / 2)
            val sy = rc.centerY() + (y / 34.5f).coerceIn(-1f, 1f) * (hh / 2)
            paint.style = Paint.Style.FILL
            paint.color = if (mmBlue[i]) Color.parseColor("#2979FF") else Color.parseColor("#F44336")
            canvas.drawCircle(sx, sy, dot, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f * s
            paint.color = Color.WHITE
            canvas.drawCircle(sx, sy, dot, paint)
        }
        if (!mmBallX.isNaN() && !mmBallY.isNaN()) {
            val bx = cx + (mmBallX / 49f).coerceIn(-1f, 1f) * (w / 2)
            val by = rc.centerY() + (mmBallY / 34.5f).coerceIn(-1f, 1f) * (hh / 2)
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            canvas.drawCircle(bx, by, dot * 0.6f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f * s
            paint.color = Color.BLACK
            canvas.drawCircle(bx, by, dot * 0.6f, paint)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        mmRunning = false
        mmHandler.removeCallbacks(mmTick)
        pointerTarget.clear()
        stickX = 0f; stickY = 0f
        dpadUp = false; dpadDown = false; dpadLeft = false; dpadRight = false
        pressedKeys.clear()
        pushState()
    }

    // ---------- geometria ----------

    private fun s() = height / 768f
    private fun px(x: Float, anchor: Int): Float = when (anchor) {
        0 -> x * s()
        1 -> width - (1376f - x) * s()
        else -> width / 2f + (x - 688f) * s()
    }
    private fun btnX(b: Btn) = px(b.x, b.anchor)
    private fun btnY(b: Btn) = b.y * s()
    private fun btnR(b: Btn) = b.r * s() * controlScale
    private fun stickCx() = px(stickX0, 0)
    private fun stickCy() = stickY0 * s()
    private fun stickR() = stickR0 * s() * controlScale
    private fun dpadCx() = px(dpadX0, 0)
    private fun dpadCy() = dpadY0 * s()
    private fun dpadHalf() = dpadHalf0 * s() * controlScale

    private fun hit(x: Float, y: Float): Int {
        for ((i, b) in buttons.withIndex()) {
            val dx = x - btnX(b)
            val dy = y - btnY(b)
            val r = btnR(b) * 1.15f
            if (dx * dx + dy * dy <= r * r) return 100 + i
        }
        if (Math.abs(x - dpadCx()) <= dpadHalf() * 1.3f && Math.abs(y - dpadCy()) <= dpadHalf() * 1.3f) return 1
        val sdx = x - stickCx()
        val sdy = y - stickCy()
        val sr = stickR() * 1.25f
        if (sdx * sdx + sdy * sdy <= sr * sr) return 0
        return -1
    }

    // ---------- toque ----------

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val t = hit(e.getX(i), e.getY(i))
                if (t == -1) return pointerTarget.isNotEmpty()
                pointerTarget[e.getPointerId(i)] = t
                updateTarget(t, e.getX(i), e.getY(i))
            }

            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val t = pointerTarget[e.getPointerId(i)] ?: continue
                    updateTarget(t, e.getX(i), e.getY(i))
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val id = e.getPointerId(e.actionIndex)
                val t = pointerTarget.remove(id)
                if (t != null) releaseTarget(t)
            }

            MotionEvent.ACTION_CANCEL -> {
                pointerTarget.clear()
                stickX = 0f; stickY = 0f
                dpadUp = false; dpadDown = false; dpadLeft = false; dpadRight = false
            }
        }
        recomputePressed()
        pushState()
        invalidate()
        return pointerTarget.isNotEmpty() || e.actionMasked == MotionEvent.ACTION_UP
    }

    private fun updateTarget(t: Int, x: Float, y: Float) {
        when {
            t == 0 -> {
                var dx = x - stickCx()
                var dy = y - stickCy()
                val r = stickR()
                val len = Math.sqrt((dx * dx + dy * dy).toDouble()).toFloat()
                if (len > r) {
                    dx = dx / len * r
                    dy = dy / len * r
                }
                stickX = dx / r
                stickY = dy / r
            }

            t == 1 -> {
                val dx = x - dpadCx()
                val dy = y - dpadCy()
                val th = dpadHalf() / 3f
                dpadUp = dy < -th
                dpadDown = dy > th
                dpadLeft = dx < -th
                dpadRight = dx > th
            }
        }
    }

    private fun releaseTarget(t: Int) {
        if (t == 0) {
            stickX = 0f
            stickY = 0f
        } else if (t == 1) {
            dpadUp = false; dpadDown = false; dpadLeft = false; dpadRight = false
        }
    }

    private fun recomputePressed() {
        pressedKeys.clear()
        for (t in pointerTarget.values) {
            if (t >= 100) pressedKeys.add(buttons[t - 100].key)
        }
    }

    // ---------- envio para o emulador ----------

    private fun pushState() {
        val want = HashMap<Int, Double>()
        want[InputOverrider.ControlId.NUNCHUK_STICK_X] = stickX.toDouble()
        want[InputOverrider.ControlId.NUNCHUK_STICK_Y] = -stickY.toDouble()
        want[InputOverrider.ControlId.WIIMOTE_DPAD_UP] = if (dpadUp) 1.0 else 0.0
        want[InputOverrider.ControlId.WIIMOTE_DPAD_DOWN] = if (dpadDown) 1.0 else 0.0
        want[InputOverrider.ControlId.WIIMOTE_DPAD_LEFT] = if (dpadLeft) 1.0 else 0.0
        want[InputOverrider.ControlId.WIIMOTE_DPAD_RIGHT] = if (dpadRight) 1.0 else 0.0
        for (b in buttons) {
            val ids = targets[b.key] ?: continue
            val on = pressedKeys.contains(b.key)
            for (id in ids) {
                // se dois botões apontam para o mesmo botão do Wii, qualquer um apertado vale
                if (on || !want.containsKey(id)) {
                    want[id] = if (on) 1.0 else (want[id] ?: 0.0)
                }
            }
        }
        for ((id, v) in want) {
            if (sent[id] != v) {
                try {
                    InputOverrider.setControlState(0, id, v)
                } catch (_: Throwable) {
                }
                sent[id] = v
            }
        }
    }

    // ---------- desenho ----------

    override fun onDraw(canvas: Canvas) {
        val s = s()
        drawText(canvas, "MOVER", stickCx(), 458f * s, 35f * s, Paint.Align.CENTER)
        drawMinimap(canvas)
        drawStick(canvas)
        drawDpad(canvas)
        for (b in buttons) drawButton(canvas, b)
    }

    private fun drawText(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        size: Float,
        align: Paint.Align,
        color: Int = Color.WHITE
    ) {
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = color
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
        paint.textSize = size
        paint.textAlign = align
        paint.setShadowLayer(size * 0.15f, 0f, 0f, Color.BLACK)
        canvas.drawText(text, x, y, paint)
        paint.clearShadowLayer()
    }

    private fun drawStick(canvas: Canvas) {
        val s = s()
        val cx = stickCx()
        val cy = stickCy()
        val r = stickR()
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#661B5E8A")
        canvas.drawCircle(cx, cy, r, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 10f * s
        paint.color = Color.parseColor("#CFE3F0")
        canvas.drawCircle(cx, cy, r, paint)
        paint.strokeWidth = 4f * s
        paint.color = Color.parseColor("#5529B6F6")
        canvas.drawCircle(cx, cy, r * 0.78f, paint)

        // setinhas
        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#4FC3F7")
        val a = r * 0.12f
        triangle(canvas, cx, cy - r * 0.9f, a, 0)
        triangle(canvas, cx, cy + r * 0.9f, a, 2)
        triangle(canvas, cx - r * 0.9f, cy, a, 3)
        triangle(canvas, cx + r * 0.9f, cy, a, 1)

        // manche
        val kx = cx + stickX * r * 0.45f
        val ky = cy + stickY * r * 0.45f
        paint.color = Color.parseColor("#1565C0")
        canvas.drawCircle(kx, ky, r * 0.5f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 5f * s
        paint.color = Color.parseColor("#81D4FA")
        canvas.drawCircle(kx, ky, r * 0.5f, paint)
    }

    // dir: 0 cima, 1 direita, 2 baixo, 3 esquerda
    private fun triangle(canvas: Canvas, x: Float, y: Float, a: Float, dir: Int) {
        path.reset()
        when (dir) {
            0 -> { path.moveTo(x, y - a); path.lineTo(x - a, y + a); path.lineTo(x + a, y + a) }
            2 -> { path.moveTo(x, y + a); path.lineTo(x - a, y - a); path.lineTo(x + a, y - a) }
            3 -> { path.moveTo(x - a, y); path.lineTo(x + a, y - a); path.lineTo(x + a, y + a) }
            else -> { path.moveTo(x + a, y); path.lineTo(x - a, y - a); path.lineTo(x - a, y + a) }
        }
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun drawDpad(canvas: Canvas) {
        val s = s()
        val cx = dpadCx()
        val cy = dpadCy()
        val h = dpadHalf()
        val arm = h * 0.64f
        paint.shader = null
        val rects = listOf(
            RectF(cx - arm / 2, cy - h, cx + arm / 2, cy + h),
            RectF(cx - h, cy - arm / 2, cx + h, cy + arm / 2)
        )
        for (rc in rects) {
            paint.style = Paint.Style.FILL
            paint.color = Color.parseColor("#B01B3A5C")
            canvas.drawRoundRect(rc, 10f * s, 10f * s, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 4f * s
            paint.color = Color.parseColor("#4FC3F7")
            canvas.drawRoundRect(rc, 10f * s, 10f * s, paint)
        }
        paint.style = Paint.Style.FILL
        val a = h * 0.16f
        paint.color = if (dpadUp) Color.WHITE else Color.parseColor("#81D4FA")
        triangle(canvas, cx, cy - h * 0.7f, a, 0)
        paint.color = if (dpadDown) Color.WHITE else Color.parseColor("#81D4FA")
        triangle(canvas, cx, cy + h * 0.7f, a, 2)
        paint.color = if (dpadLeft) Color.WHITE else Color.parseColor("#81D4FA")
        triangle(canvas, cx - h * 0.7f, cy, a, 3)
        paint.color = if (dpadRight) Color.WHITE else Color.parseColor("#81D4FA")
        triangle(canvas, cx + h * 0.7f, cy, a, 1)
    }

    private fun drawButton(canvas: Canvas, b: Btn) {
        val s = s()
        val cx = btnX(b)
        val cy = btnY(b)
        val r = btnR(b)
        val pressed = pressedKeys.contains(b.key)

        // brilho de fundo
        val glow: Int? = when (b.style) {
            2 -> Color.parseColor("#FF6D00")
            3, 5 -> Color.parseColor("#40C4FF")
            0 -> if (pressed) Color.parseColor("#4FC3F7") else null
            else -> null
        }
        if (glow != null) {
            paint.style = Paint.Style.FILL
            paint.shader = RadialGradient(
                cx, cy, r * 1.5f,
                intArrayOf(glow, Color.TRANSPARENT), floatArrayOf(0.62f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r * 1.5f, paint)
            paint.shader = null
        }

        val fill: Int
        val stroke: Int
        when (b.style) {
            1 -> { fill = Color.parseColor("#EE3A3F45"); stroke = Color.parseColor("#CFD8DC") }
            2 -> { fill = Color.parseColor("#EE2B1A12"); stroke = Color.parseColor("#FF6D00") }
            3 -> { fill = Color.parseColor("#EE0D2A4A"); stroke = Color.parseColor("#B0BEC5") }
            4 -> { fill = Color.parseColor("#EE0D1520"); stroke = Color.parseColor("#9C8A5A") }
            5 -> { fill = Color.parseColor("#EE16324F"); stroke = Color.parseColor("#B0BEC5") }
            else -> { fill = Color.parseColor("#EE123A6B"); stroke = Color.parseColor("#4FC3F7") }
        }
        paint.style = Paint.Style.FILL
        paint.color = fill
        canvas.drawCircle(cx, cy, r, paint)

        if (b.style == 5) {
            // duas setas circulares
            val rc = RectF(cx - r * 0.62f, cy - r * 0.62f, cx + r * 0.62f, cy + r * 0.62f)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = r * 0.13f
            paint.strokeCap = Paint.Cap.ROUND
            paint.color = Color.parseColor("#7781D4FA")
            canvas.drawArc(rc, 200f, 125f, false, paint)
            canvas.drawArc(rc, 20f, 125f, false, paint)
            paint.strokeCap = Paint.Cap.BUTT
        }

        if (b.style == 3) {
            // raio
            path.reset()
            path.moveTo(cx + r * 0.1f, cy - r * 0.8f)
            path.lineTo(cx - r * 0.35f, cy + r * 0.05f)
            path.lineTo(cx - r * 0.02f, cy + r * 0.05f)
            path.lineTo(cx - r * 0.15f, cy + r * 0.8f)
            path.lineTo(cx + r * 0.4f, cy - r * 0.15f)
            path.lineTo(cx + r * 0.05f, cy - r * 0.15f)
            path.close()
            paint.color = Color.parseColor("#6640C4FF")
            canvas.drawPath(path, paint)
        }

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 7f * s
        paint.color = stroke
        canvas.drawCircle(cx, cy, r, paint)

        if (pressed) {
            paint.style = Paint.Style.FILL
            paint.color = Color.parseColor("#66FFFFFF")
            canvas.drawCircle(cx, cy, r, paint)
        }

        val label = b.key
        val factor = when {
            label.length <= 1 -> 0.7f
            label.length <= 3 -> 0.55f
            label.length <= 6 -> 0.42f
            else -> 0.32f
        }
        drawText(
            canvas, label, cx, cy + r * factor * 0.35f, r * factor, Paint.Align.CENTER,
            if (b.style == 2) Color.parseColor("#FFC107") else Color.WHITE
        )
    }
}

// endereço (na memória do Wii) do vetor de personagens: bola + 22 jogadores, 0x100 bytes cada
private const val MM_ADDR = 0x8051F6A8.toInt()
private const val MM_LEN = 0x1700

/** Lê a memória do jogo (função nativa criada no build do Dolphin). */
object InazumaMemory {
    @JvmStatic
    external fun read(address: Int, out: ByteArray): Boolean
}

// FIM
