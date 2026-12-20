package com.tado.goshbolsas

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View

/**
 * Gráfico de barras de las 24 horas del día: una barra por hora con lo ganado (en pesos).
 * La hora pico va resaltada y con su valor encima. Tocar una barra muestra su detalle abajo.
 */
@SuppressLint("ViewConstructor")
class BarrasHoras(c: Context, private val valores: DoubleArray, private val detalle: (Int) -> String) : View(c) {
    private val d = c.resources.displayMetrics.density
    private val pico = valores.indices.maxByOrNull { valores[it] }?.takeIf { valores[it] > 0 } ?: -1
    private var elegida = pico
    private val barra = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4B8B6A.toInt() }
    private val barraPico = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.VERDE }
    private val barraElegida = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.AMARILLO }
    private val eje = Paint().apply { color = 0xFF3A4350.toInt(); strokeWidth = d }
    private val texto = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.SUAVE; textSize = 10 * d; textAlign = Paint.Align.CENTER }
    private val valor = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.TEXTO; textSize = 11 * d; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    var alElegir: ((String) -> Unit)? = null

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (190 * d).toInt())

    override fun onDraw(cv: Canvas) {
        val arriba = 22 * d; val abajo = height - 20 * d
        val ancho = width.toFloat() / 24
        val max = (valores.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
        cv.drawLine(0f, abajo, width.toFloat(), abajo, eje)
        for (i in 0 until 24) {
            val x0 = i * ancho + 1 * d; val x1 = (i + 1) * ancho - 1 * d      // 2 dp de espacio entre barras
            val alto = ((valores[i] / max) * (abajo - arriba)).toFloat()
            if (valores[i] > 0) {
                val r = RectF(x0, abajo - maxOf(alto, 2 * d), x1, abajo)
                val p = when (i) { elegida -> barraElegida; pico -> barraPico; else -> barra }
                cv.drawRoundRect(r, 3 * d, 3 * d, p)
                cv.drawRect(r.left, r.bottom - minOf(r.height(), 3 * d), r.right, r.bottom, p)   // base recta
            }
            if (i % 3 == 0) cv.drawText(hora12(i), x0 + ancho / 2, height - 5 * d, texto)
        }
        val e = if (elegida >= 0) elegida else pico
        if (e >= 0 && valores[e] > 0) {
            val x = e * ancho + ancho / 2
            val y = abajo - ((valores[e] / max) * (abajo - arriba)).toFloat() - 6 * d
            valor.textAlign = when { x < 40 * d -> Paint.Align.LEFT; x > width - 40 * d -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
            cv.drawText(Ui.cop(valores[e]), x, y, valor)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (ev.action == MotionEvent.ACTION_DOWN || ev.action == MotionEvent.ACTION_MOVE) {
            val i = (ev.x / (width.toFloat() / 24)).toInt().coerceIn(0, 23)
            if (i != elegida) { elegida = i; invalidate(); alElegir?.invoke(detalle(i)) }
            parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }
        return super.onTouchEvent(ev)
    }

    companion object {
        fun hora12(h: Int) = when { h == 0 -> "12a"; h < 12 -> "${h}a"; h == 12 -> "12p"; else -> "${h - 12}p" }
        fun rango(h: Int) = "${hora12(h)}–${hora12((h + 1) % 24)}".replace("a", " a. m.").replace("p", " p. m.")
    }
}
