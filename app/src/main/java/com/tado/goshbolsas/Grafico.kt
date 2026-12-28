package com.tado.goshbolsas

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout

/**
 * Vista con una animación corta que corre UNA vez al aparecer y se detiene sola.
 * Todo se dibuja en el lienzo: no cambia textos ni tamaños, así que no despierta al servicio ni recarga los celulares sencillos.
 */
abstract class Animada(c: Context, private val mover: Boolean) : View(c) {
    protected val d = c.resources.displayMetrics.density
    protected var avance = if (mover) 0f else 1f
    private var anim: ValueAnimator? = null
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (mover && avance == 0f) anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 800; interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener { avance = it.animatedValue as Float; invalidate() }; start()
        }
    }
    override fun onDetachedFromWindow() { anim?.cancel(); avance = 1f; super.onDetachedFromWindow() }
}

/**
 * Aro principal, como el del logo: el centro dice cuánto van y el aro se llena según un día normal.
 * [desde] es lo que mostraba antes: al actualizarse solo, el número sube desde ahí.
 */
@SuppressLint("ViewConstructor")
class Aro(c: Context, private val arriba: String, private val valor: Double, private val meta: Double, private val abajo: String, private val desde: Double = 0.0, mover: Boolean = true) : Animada(c, mover) {
    private val pista = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Ui.REALCE }
    private val lleno = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val inicio = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.ROSA }
    private val punta = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFF6D6.toInt() }
    private val letra = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val caja = RectF()
    private val escala = resources.configuration.fontScale.coerceIn(0.85f, 1.2f)

    init {
        layoutParams = LinearLayout.LayoutParams(-1, -2)
        contentDescription = "$arriba ${Ui.cop(valor)}. $abajo"
    }
    override fun onMeasure(w: Int, h: Int) { val a = MeasureSpec.getSize(w); setMeasuredDimension(a, minOf(a, (256 * d).toInt())) }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val g = 16 * d; val r = h / 2f - 12 * d
        pista.strokeWidth = g; lleno.strokeWidth = g
        caja.set(w / 2f - r, h / 2f - r, w / 2f + r, h / 2f + r)
        lleno.shader = SweepGradient(w / 2f, h / 2f, intArrayOf(Ui.ROSA, 0xFFFF8A3D.toInt(), Ui.AMARILLO), floatArrayOf(0f, 0.5f, 1f))
            .apply { setLocalMatrix(Matrix().apply { setRotate(-90f, w / 2f, h / 2f) }) }
    }

    private fun linea(cv: Canvas, s: String, y: Float, tam: Float, color: Int, negrita: Boolean, ancho: Float) {
        letra.typeface = Ui.letra(context, negrita); letra.color = color; letra.textSize = tam * d * escala
        val m = letra.measureText(s); if (m > ancho) letra.textSize *= ancho / m
        cv.drawText(s, width / 2f, y, letra)
    }

    override fun onDraw(cv: Canvas) {
        val v = desde + (valor - desde) * avance
        val r = caja.width() / 2; val cx = width / 2f; val cy = height / 2f
        cv.drawOval(caja, pista)
        val f = if (meta > 0) (v / meta).coerceIn(0.0, 1.0).toFloat() else 0f
        if (f > 0f) {
            val g = maxOf(f * 360f, 1f)
            if (f < 0.97f) cv.drawCircle(cx, cy - r, 8 * d, inicio)      // comienzo redondeado
            cv.drawArc(caja, -90f, g, false, lleno)
            val a = Math.toRadians(g - 90.0)
            cv.drawCircle(cx + r * Math.cos(a).toFloat(), cy + r * Math.sin(a).toFloat(), 11 * d, punta)
        }
        val dentro = (r - 14 * d) * 2
        linea(cv, arriba, cy - 34 * d, 14f, Ui.SUAVE, false, dentro * 0.8f)
        linea(cv, Ui.cop(v), cy + 14 * d, 42f, Ui.TEXTO, true, dentro * 0.9f)
        linea(cv, abajo, cy + 42 * d, 13f, Ui.AMARILLO, false, dentro * 0.78f)
    }
}

/** Barra horizontal de avance. */
@SuppressLint("ViewConstructor")
class Barra(c: Context, private val f: Float, color: Int, mover: Boolean, private val alto: Int = 10) : Animada(c, mover) {
    private val pista = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Ui.REALCE }
    private val lleno = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    init { layoutParams = LinearLayout.LayoutParams(-1, -2) }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (alto * d).toInt())
    override fun onDraw(cv: Canvas) {
        val h = height.toFloat()
        cv.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, pista)
        if (f > 0f) cv.drawRoundRect(0f, 0f, maxOf(h, width * f.coerceAtMost(1f) * avance), h, h / 2, h / 2, lleno)
    }
}

/** Un celular dibujado por cada cuenta, del color de su estado. */
@SuppressLint("ViewConstructor")
class Celulares(c: Context, private val colores: IntArray, mover: Boolean) : Animada(c, mover) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ancho = 18 * d; private val alto = 30 * d; private val hueco = 9 * d
    init { layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * d).toInt() } }
    private fun porFila(w: Int) = ((w + hueco) / (ancho + hueco)).toInt().coerceAtLeast(1)
    override fun onMeasure(w: Int, h: Int) {
        val a = MeasureSpec.getSize(w); val filas = (colores.size + porFila(a) - 1) / porFila(a)
        setMeasuredDimension(a, (filas * alto + maxOf(0, filas - 1) * hueco).toInt())
    }
    override fun onDraw(cv: Canvas) {
        val n = porFila(width)
        colores.forEachIndexed { i, col ->
            // Van apareciendo uno tras otro.
            val a = ((avance * (colores.size + 3) - i) / 3f).coerceIn(0f, 1f)
            val x = (i % n) * (ancho + hueco); val y = (i / n) * (alto + hueco)
            p.color = col; p.alpha = (255 * a).toInt()
            cv.drawRoundRect(x, y, x + ancho, y + alto, 4.5f * d, 4.5f * d, p)
            p.color = Ui.TARJETA; p.alpha = (150 * a).toInt()
            cv.drawRoundRect(x + 2.5f * d, y + 4 * d, x + ancho - 2.5f * d, y + alto - 6 * d, 1.5f * d, 1.5f * d, p)
            cv.drawCircle(x + ancho / 2, y + alto - 3 * d, 1.3f * d, p)
        }
    }
}

/**
 * Gráfico de barras de las 24 horas del día: una barra por hora con lo ganado (en pesos).
 * La hora pico va en oro. Tocar o arrastrar el dedo muestra cada hora.
 */
@SuppressLint("ViewConstructor")
class BarrasHoras(c: Context, private val valores: DoubleArray, mover: Boolean = true, private val detalle: (Int) -> String) : Animada(c, mover) {
    private val pico = valores.indices.maxByOrNull { valores[it] }?.takeIf { valores[it] > 0 } ?: -1
    private var elegida = pico
    private val barra = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF7C5FE0.toInt() }
    private val barraPico = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.AMARILLO }
    private val columna = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.REALCE }
    private val eje = Paint().apply { color = Ui.LINEA; strokeWidth = d }
    private val texto = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.SUAVE; textSize = 10 * d; textAlign = Paint.Align.CENTER; typeface = Ui.letra(c) }
    private val valor = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.TEXTO; textSize = 13 * d; textAlign = Paint.Align.CENTER; typeface = Ui.letra(c, true) }
    private val r = RectF()
    private var x0 = 0f; private var y0 = 0f
    var alElegir: ((String) -> Unit)? = null

    init { contentDescription = if (pico >= 0) "Ganancias por hora. Mejor hora: ${detalle(pico)}" else "Ganancias por hora" }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (190 * d).toInt())

    override fun onDraw(cv: Canvas) {
        val arriba = 26 * d; val abajo = height - 22 * d
        val ancho = width.toFloat() / 24
        val max = (valores.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
        if (elegida >= 0) cv.drawRoundRect(elegida * ancho, arriba - 4 * d, (elegida + 1) * ancho, abajo, 4 * d, 4 * d, columna)
        cv.drawLine(0f, abajo, width.toFloat(), abajo, eje)
        for (i in 0 until 24) {
            val x0 = i * ancho + 1 * d; val x1 = (i + 1) * ancho - 1 * d      // 2 dp de espacio entre barras
            val alto = ((valores[i] / max) * (abajo - arriba)).toFloat() * avance
            if (valores[i] > 0) {
                r.set(x0, abajo - maxOf(alto, 2 * d), x1, abajo)
                val p = if (i == pico) barraPico else barra
                cv.drawRoundRect(r, 3 * d, 3 * d, p)
                cv.drawRect(r.left, r.bottom - minOf(r.height(), 3 * d), r.right, r.bottom, p)   // base recta
            }
            if (i % 3 == 0) cv.drawText(hora12(i), x0 + ancho / 2, height - 6 * d, texto)
        }
        if (elegida >= 0) {
            val x = elegida * ancho + ancho / 2
            val m = valor.measureText(Ui.cop(valores[elegida])) / 2
            cv.drawText(Ui.cop(valores[elegida]), x.coerceIn(m, maxOf(m, width - m)), 14 * d, valor)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (ev.action == MotionEvent.ACTION_DOWN || ev.action == MotionEvent.ACTION_MOVE) {
            val i = (ev.x / (width.toFloat() / 24)).toInt().coerceIn(0, 23)
            if (i != elegida) { elegida = i; invalidate(); alElegir?.invoke(detalle(i)) }
            // De lado recorre las horas; hacia arriba o abajo se sigue moviendo la pantalla.
            if (ev.action == MotionEvent.ACTION_DOWN) { x0 = ev.x; y0 = ev.y }
            else if (Math.abs(ev.x - x0) > 8 * d && Math.abs(ev.x - x0) > Math.abs(ev.y - y0)) parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }
        return super.onTouchEvent(ev)
    }

    companion object {
        fun hora12(h: Int) = when { h == 0 -> "12a"; h < 12 -> "${h}a"; h == 12 -> "12p"; else -> "${h - 12}p" }
        fun rango(h: Int) = "${hora12(h)}–${hora12((h + 1) % 24)}".replace("a", " a. m.").replace("p", " p. m.")
    }
}
